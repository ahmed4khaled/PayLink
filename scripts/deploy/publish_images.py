"""Publish already-built, smoke-tested Docker images under immutable source SHA tags.

This helper never builds an image. It tags the exact local image, fails closed on
registry inspection errors, and verifies the registry config and manifest digest.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from typing import Callable


DIGEST_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
MANIFEST_UNKNOWN_RE = re.compile(r"(?:manifest unknown|no such manifest|MANIFEST_UNKNOWN|\bnot found\b)", re.I)
AUTH_RE = re.compile(r"(?:unauthorized|authentication required|denied:|forbidden|HTTP 401|HTTP 403|\b401\b|\b403\b)", re.I)
NETWORK_RE = re.compile(r"(?:timeout|timed out|connection refused|connection reset|TLS handshake|no such host|i/o timeout|network is unreachable|unexpected EOF|temporary failure)", re.I)


class PublicationError(RuntimeError):
    """A registry or image publication operation failed safely."""


def _invoke(runner: Callable, command: list[str], operation: str):
    try:
        result = runner(command, capture_output=True, text=True, timeout=180, check=False)
    except subprocess.TimeoutExpired as error:
        raise PublicationError(f"{operation}: network operation timed out") from error
    except OSError as error:
        raise PublicationError(f"{operation}: Docker command could not be started") from error
    return result


def _registry_failure(detail: str, operation: str) -> PublicationError:
    if AUTH_RE.search(detail):
        return PublicationError(f"{operation}: registry authentication or authorization failed")
    if NETWORK_RE.search(detail):
        return PublicationError(f"{operation}: registry network request failed")
    return PublicationError(f"{operation}: registry request failed; refusing to change the tag")


def _local_image_id(runner: Callable, image: str) -> str:
    result = _invoke(runner, ["docker", "image", "inspect", image, "--format", "{{.Id}}"],
                     "local image inspection")
    image_id = result.stdout.strip()
    if result.returncode or not DIGEST_RE.fullmatch(image_id):
        raise PublicationError("smoke-tested local image is missing or has an invalid image ID")
    return image_id


def _descriptor_identity(runner: Callable, image: str, local_id: str) -> bool:
    """Docker 29 containerd IDs identify a manifest/index, not its config blob."""
    result = _invoke(runner, ["docker", "image", "inspect", image, "--format", "{{json .Descriptor}}"],
                     "local descriptor inspection")
    if result.returncode:
        raise PublicationError("could not inspect local image descriptor")
    try:
        descriptor = json.loads(result.stdout)
    except json.JSONDecodeError:
        descriptor = None  # Classic image stores render an absent Descriptor as <nil>.
    if not descriptor:
        return False
    if not isinstance(descriptor, dict) or descriptor.get("digest") != local_id:
        raise PublicationError("local image descriptor does not match its image identity")
    return True


def _remote_manifest(runner: Callable, reference: str, *, allow_missing: bool) -> dict | None:
    result = _invoke(runner, ["docker", "buildx", "imagetools", "inspect", reference, "--raw"],
                     "registry tag inspection")
    if result.returncode:
        detail = (result.stderr or result.stdout or "").strip()
        if AUTH_RE.search(detail):
            raise PublicationError("registry tag inspection: registry authentication or authorization failed")
        if allow_missing and MANIFEST_UNKNOWN_RE.search(detail):
            return None
        if NETWORK_RE.search(detail):
            raise PublicationError("registry tag inspection: registry network request failed")
        raise PublicationError("registry tag inspection failed; refusing to assume the tag is absent")
    try:
        manifest = json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise PublicationError("registry returned an unsupported or incomplete image manifest") from error
    if not isinstance(manifest, dict) or not isinstance(manifest.get("schemaVersion"), int) \
            or not (isinstance(manifest.get("config"), dict) or isinstance(manifest.get("manifests"), list)):
        raise PublicationError("registry returned an unsupported or incomplete image manifest")
    return manifest


def _remote_config_digest(runner: Callable, repository: str, manifest: dict,
                          platform: str, depth: int = 0) -> str:
    config = manifest.get("config")
    if isinstance(config, dict):
        digest = config.get("digest")
        if not isinstance(digest, str) or not DIGEST_RE.fullmatch(digest):
            raise PublicationError("registry image manifest has an invalid config digest")
        return digest

    descriptors = manifest.get("manifests")
    if not isinstance(descriptors, list) or depth >= 3:
        raise PublicationError("registry image index has no supported platform image manifest")
    try:
        operating_system, architecture = platform.split("/", maxsplit=1)
    except ValueError as error:
        raise PublicationError("local image platform is invalid") from error
    matching = [descriptor for descriptor in descriptors
                if isinstance(descriptor, dict)
                and isinstance(descriptor.get("platform"), dict)
                and descriptor["platform"].get("os") == operating_system
                and descriptor["platform"].get("architecture") == architecture]
    if len(matching) != 1:
        raise PublicationError("registry image index does not identify exactly one local platform image")
    child_digest = matching[0].get("digest")
    if not isinstance(child_digest, str) or not DIGEST_RE.fullmatch(child_digest):
        raise PublicationError("registry image index has an invalid platform manifest digest")
    child = _remote_manifest(runner, f"{repository}@{child_digest}", allow_missing=False)
    if child is None:
        raise PublicationError("registry platform image manifest is missing")
    return _remote_config_digest(runner, repository, child, platform, depth + 1)


def _verify_remote_image(runner: Callable, repository: str, manifest: dict,
                         local_id: str, platform: str, descriptor_reference: str | None = None) -> None:
    if descriptor_reference:
        if _remote_manifest_digest(runner, descriptor_reference) != local_id:
            raise PublicationError("refusing to overwrite or record a registry tag with different image content")
        return
    remote_config = _remote_config_digest(runner, repository, manifest, platform)
    if remote_config != local_id:
        raise PublicationError("refusing to overwrite or record a registry tag with different image content")


def _remote_manifest_digest(runner: Callable, reference: str) -> str:
    result = _invoke(runner, ["docker", "buildx", "imagetools", "inspect", reference],
                     "registry digest inspection")
    if result.returncode:
        raise _registry_failure((result.stderr or result.stdout or "").strip(), "registry digest inspection")
    match = re.search(r"(?m)^Digest:\s*(sha256:[0-9a-f]{64})\s*$", result.stdout)
    if not match or not DIGEST_RE.fullmatch(match.group(1)):
        raise PublicationError("registry did not return a valid manifest digest")
    return match.group(1)


def _check_push_error(detail: str) -> PublicationError:
    if AUTH_RE.search(detail):
        return PublicationError("registry push: registry authentication or authorization failed")
    if NETWORK_RE.search(detail):
        return PublicationError("registry push: network request failed")
    # Docker's error was previously discarded, making real publication failures
    # impossible to diagnose. Keep bounded diagnostics without credentials.
    for key, value in os.environ.items():
        if value and any(word in key.lower() for word in ("token", "password", "secret")):
            detail = detail.replace(value, "[REDACTED]")
    detail = re.sub(r"(?i)(bearer\s+|(?:token|password|secret|authorization)[=:]\s*)\S+",
                    r"\1[REDACTED]", detail)
    return PublicationError("registry push failed: " + detail[-2000:])


def publish_image(local_image: str, repository: str, source_sha: str,
                  runner: Callable = subprocess.run, platform: str = "linux/amd64") -> str:
    if not re.fullmatch(r"[0-9a-f]{40}", source_sha):
        raise PublicationError("source SHA must be a full lowercase commit SHA")
    local_id = _local_image_id(runner, local_image)
    reference = f"{repository}:{source_sha}"
    descriptor_reference = reference if _descriptor_identity(runner, local_image, local_id) else None

    tagged = _invoke(runner, ["docker", "image", "tag", local_image, reference], "local image tagging")
    if tagged.returncode:
        raise PublicationError("smoke-tested local image could not be tagged for publication")
    if _local_image_id(runner, reference) != local_id:
        raise PublicationError("tagged registry reference does not identify the smoke-tested image")

    manifest = _remote_manifest(runner, reference, allow_missing=True)
    if manifest is not None:
        _verify_remote_image(runner, repository, manifest, local_id, platform, descriptor_reference)
        return _remote_manifest_digest(runner, reference)

    pushed = _invoke(runner, ["docker", "push", reference], "registry push")
    if pushed.returncode:
        raise _check_push_error((pushed.stderr or pushed.stdout or "").strip())

    manifest = _remote_manifest(runner, reference, allow_missing=True)
    if manifest is None:
        raise PublicationError("registry tag is still missing after a successful image push")
    _verify_remote_image(runner, repository, manifest, local_id, platform, descriptor_reference)
    remote_digest = _remote_manifest_digest(runner, reference)
    return remote_digest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--application-local", required=True)
    parser.add_argument("--application-repository", required=True)
    parser.add_argument("--provider-local", required=True)
    parser.add_argument("--provider-repository", required=True)
    parser.add_argument("--extra-image", action="append", default=[], help="provider-name=local-image")
    parser.add_argument("--infrastructure-file", type=Path)
    parser.add_argument("--manifest-output", type=Path)
    args = parser.parse_args()
    try:
        application_digest = publish_image(args.application_local, args.application_repository, args.sha)
        provider_digest = publish_image(args.provider_local, args.provider_repository, args.sha)
        if args.manifest_output:
            import release
            providers = {"electroco-v1": f"{args.provider_repository}@{provider_digest}"}
            for extra in args.extra_image:
                name, local = extra.split("=", 1)
                repo = release.PROVIDER_REPOSITORIES[name]
                providers[name] = repo + "@" + publish_image(local, repo, args.sha)
            hashes, checksums = release.migration_inventory(Path.cwd())
            manifest = release.make_manifest(args.sha, application_digest, provider_digest, hashes, checksums)
            manifest.update(schema=2, provider_images=providers,
                            infrastructure_images=json.loads(args.infrastructure_file.read_text()))
            release.validate_manifest(manifest)
            args.manifest_output.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    except PublicationError as error:
        print(f"IMAGE_PUBLICATION_ERROR: {error}", file=sys.stderr)
        return 1

    outputs = {"application_digest": application_digest, "provider_digest": provider_digest}
    output_path = os.environ.get("GITHUB_OUTPUT")
    if not output_path:
        raise PublicationError("GITHUB_OUTPUT is required to record registry digests")
    with open(output_path, "a", encoding="utf-8") as stream:
        for name, digest in outputs.items():
            if not DIGEST_RE.fullmatch(digest):
                raise PublicationError("refusing to record an invalid registry digest")
            stream.write(f"{name}={digest}\n")
    print("Published or verified the exact smoke-tested application and provider images.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
