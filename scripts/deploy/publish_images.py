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


def _remote_manifest_exists(runner: Callable, reference: str) -> bool:
    result = _invoke(runner, ["docker", "buildx", "imagetools", "inspect", reference, "--raw"],
                     "registry tag inspection")
    if result.returncode:
        detail = (result.stderr or result.stdout or "").strip()
        if AUTH_RE.search(detail):
            raise PublicationError("registry tag inspection: registry authentication or authorization failed")
        if MANIFEST_UNKNOWN_RE.search(detail):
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
    return True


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
    return PublicationError("registry push failed; inspect the protected workflow logs")


def publish_image(local_image: str, repository: str, source_sha: str,
                  runner: Callable = subprocess.run) -> str:
    if not re.fullmatch(r"[0-9a-f]{40}", source_sha):
        raise PublicationError("source SHA must be a full lowercase commit SHA")
    local_id = _local_image_id(runner, local_image)
    reference = f"{repository}:{source_sha}"

    tagged = _invoke(runner, ["docker", "image", "tag", local_image, reference], "local image tagging")
    if tagged.returncode:
        raise PublicationError("smoke-tested local image could not be tagged for publication")
    if _local_image_id(runner, reference) != local_id:
        raise PublicationError("tagged registry reference does not identify the smoke-tested image")

    if _remote_manifest_exists(runner, reference):
        remote_digest = _remote_manifest_digest(runner, reference)
        if remote_digest != local_id:
            raise PublicationError("refusing to overwrite an existing SHA tag with different image content")
        return remote_digest

    pushed = _invoke(runner, ["docker", "push", reference], "registry push")
    if pushed.returncode:
        raise _check_push_error((pushed.stderr or pushed.stdout or "").strip())

    if not _remote_manifest_exists(runner, reference):
        raise PublicationError("registry tag is still missing after a successful image push")
    remote_digest = _remote_manifest_digest(runner, reference)
    if remote_digest != local_id:
        raise PublicationError("registry tag content changed during publication; refusing to record it")
    return remote_digest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--application-local", required=True)
    parser.add_argument("--application-repository", required=True)
    parser.add_argument("--provider-local", required=True)
    parser.add_argument("--provider-repository", required=True)
    args = parser.parse_args()
    try:
        application_digest = publish_image(args.application_local, args.application_repository, args.sha)
        provider_digest = publish_image(args.provider_local, args.provider_repository, args.sha)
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
