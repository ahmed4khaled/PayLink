"""Behavioral regression tests for immutable GHCR image publication."""

import json
import subprocess
import unittest

import publish_images


SHA = "a" * 40
LOCAL_ID = "sha256:" + "1" * 64
REMOTE_DIGEST = "sha256:" + "2" * 64
DIFFERENT_REMOTE_DIGEST = "sha256:" + "4" * 64
DIFFERENT_CONFIG_DIGEST = "sha256:" + "5" * 64
CHILD_MANIFEST_DIGEST = "sha256:" + "3" * 64
DIFFERENT_CHILD_MANIFEST_DIGEST = "sha256:" + "6" * 64
REMOTE_INDEX = {
    "schemaVersion": 2,
    "mediaType": "application/vnd.oci.image.index.v1+json",
    "manifests": [{"digest": CHILD_MANIFEST_DIGEST,
                    "platform": {"os": "linux", "architecture": "amd64"}}],
}
DIFFERENT_REMOTE_INDEX = {
    "schemaVersion": 2,
    "mediaType": "application/vnd.oci.image.index.v1+json",
    "manifests": [{"digest": DIFFERENT_CHILD_MANIFEST_DIGEST,
                    "platform": {"os": "linux", "architecture": "amd64"}}],
}


class FakeRegistry:
    def __init__(self, existing=None, inspect_error=None, push_error=None, post_push=None,
                 remote_digest=REMOTE_DIGEST, post_push_digest=REMOTE_DIGEST,
                 remote_config_digest=LOCAL_ID, post_push_config_digest=LOCAL_ID):
        self.existing = existing
        self.inspect_error = inspect_error
        self.push_error = push_error
        self.post_push = post_push
        self.remote_digest = remote_digest
        self.post_push_digest = post_push_digest
        self.remote_config_digest = remote_config_digest
        self.post_push_config_digest = post_push_config_digest
        self.commands = []
        self.pushes = 0

    def __call__(self, command, **kwargs):
        self.commands.append(command)

        class Result:
            returncode = 0
            stdout = ""
            stderr = ""

        result = Result()
        if command[:3] == ["docker", "image", "inspect"]:
            result.stdout = "null" if "{{json .Descriptor}}" in command else LOCAL_ID
        elif command[:3] == ["docker", "image", "tag"]:
            pass
        elif command[:4] == ["docker", "buildx", "imagetools", "inspect"] and "--raw" in command:
            if self.inspect_error and self.pushes == 0:
                result.returncode = 1
                result.stderr = self.inspect_error
            else:
                reference = command[4]
                if reference.endswith("@" + CHILD_MANIFEST_DIGEST):
                    config_digest = self.post_push_config_digest if self.pushes else self.remote_config_digest
                    data = {"schemaVersion": 2, "mediaType": "application/vnd.oci.image.manifest.v1+json",
                            "config": {"digest": config_digest}, "layers": []}
                elif reference.endswith("@" + DIFFERENT_CHILD_MANIFEST_DIGEST):
                    data = {"schemaVersion": 2, "mediaType": "application/vnd.oci.image.manifest.v1+json",
                            "config": {"digest": DIFFERENT_CONFIG_DIGEST}, "layers": []}
                else:
                    data = self.post_push if self.pushes and self.post_push is not None else self.existing
                if data is None:
                    result.returncode = 1
                    result.stderr = "ERROR: no such manifest"
                else:
                    result.stdout = json.dumps(data)
        elif command[:4] == ["docker", "buildx", "imagetools", "inspect"]:
            result.stdout = f"Name: {command[4]}\nDigest: {self.remote_digest}\n"
        elif command[:2] == ["docker", "push"]:
            self.pushes += 1
            if self.push_error:
                result.returncode = 1
                result.stderr = self.push_error
            else:
                self.existing = REMOTE_INDEX
                self.remote_digest = self.post_push_digest
        else:
            raise AssertionError(f"unexpected Docker command: {command}")
        return result

class PublicationTests(unittest.TestCase):
    def test_publisher_local_tags_are_stable_across_job_retries(self):
        from pathlib import Path
        workflow = (Path(__file__).parents[2] / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        self.assertIn("APP_LOCAL_IMAGE: paylink-api:ci-${{ github.run_id }}\n", workflow)
        self.assertIn("MOCK_LOCAL_IMAGE: paylink-electroco-v1-mock:ci-${{ github.run_id }}\n", workflow)
        self.assertNotIn("APP_LOCAL_IMAGE: paylink-api:ci-${{ github.run_id }}-${{ github.run_attempt }}", workflow)
        self.assertNotIn("MOCK_LOCAL_IMAGE: paylink-electroco-v1-mock:ci-${{ github.run_id }}-${{ github.run_attempt }}", workflow)

    def test_containerd_index_id_is_compared_to_registry_index_not_config(self):
        registry = FakeRegistry(existing=REMOTE_INDEX, remote_digest=LOCAL_ID)
        def runner(command, **kwargs):
            result = registry(command, **kwargs)
            if "{{json .Descriptor}}" in command:
                result.stdout = json.dumps({"digest": LOCAL_ID, "mediaType": "application/vnd.oci.image.index.v1+json"})
            return result
        self.assertEqual(LOCAL_ID, publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, runner))
        self.assertEqual(0, registry.pushes)
        registry.remote_digest = DIFFERENT_REMOTE_DIGEST
        with self.assertRaisesRegex(publish_images.PublicationError, "different image content"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, runner)
        self.assertEqual(0, registry.pushes)

    def test_push_diagnostics_redact_secrets(self):
        from unittest.mock import patch
        with patch.dict(publish_images.os.environ, {"GHCR_TOKEN": "private-value"}):
            error = str(publish_images._check_push_error("missing blob private-value password=hidden"))
        self.assertIn("missing blob", error)
        self.assertNotIn("private-value", error)
        self.assertNotIn("hidden", error)

    def test_missing_tag_is_tagged_pushed_and_digest_recorded(self):
        registry = FakeRegistry()
        digest = publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        commands = registry.commands
        self.assertEqual(1, registry.pushes)
        self.assertEqual(["docker", "image", "tag", "local/app", f"ghcr.io/paylink/app:{SHA}"],
                         next(command for command in commands if command[:3] == ["docker", "image", "tag"]))
        self.assertEqual(REMOTE_DIGEST, digest)
        self.assertFalse(any("build" in command for command in commands))

    def test_repeated_publish_of_identical_content_is_idempotent(self):
        registry = FakeRegistry(existing=REMOTE_INDEX)
        digest = publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(0, registry.pushes)
        self.assertEqual(REMOTE_DIGEST, digest)

    def test_different_existing_sha_tag_is_never_overwritten(self):
        registry = FakeRegistry(existing=DIFFERENT_REMOTE_INDEX, remote_digest=DIFFERENT_REMOTE_DIGEST,
                                remote_config_digest=DIFFERENT_CONFIG_DIGEST)
        with self.assertRaisesRegex(publish_images.PublicationError, "refusing to overwrite"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(0, registry.pushes)

    def test_authentication_and_network_inspection_fail_closed(self):
        for error, expected in (("unauthorized: authentication required", "authentication"),
                                ("dial tcp: connection refused", "network")):
            with self.subTest(error=error):
                registry = FakeRegistry(inspect_error=error)
                with self.assertRaisesRegex(publish_images.PublicationError, expected):
                    publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
                self.assertEqual(0, registry.pushes)

    def test_explicit_buildx_not_found_response_is_treated_as_missing_tag(self):
        registry = FakeRegistry(inspect_error="ERROR: localhost:5000/paylink/app: not found")
        digest = publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(1, registry.pushes)
        self.assertEqual(REMOTE_DIGEST, digest)

    def test_unclassified_inspection_failure_is_not_treated_as_missing(self):
        registry = FakeRegistry(inspect_error="unexpected registry response")
        with self.assertRaisesRegex(publish_images.PublicationError, "refusing to assume"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(0, registry.pushes)

    def test_registry_authentication_failure_on_push_is_explicit(self):
        registry = FakeRegistry(push_error="denied: requested access to the resource is denied")
        with self.assertRaisesRegex(publish_images.PublicationError, "authentication or authorization"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(1, registry.pushes)

    def test_tag_with_wrong_remote_content_after_push_fails(self):
        registry = FakeRegistry(post_push=REMOTE_INDEX, post_push_digest=DIFFERENT_REMOTE_DIGEST,
                                post_push_config_digest=DIFFERENT_CONFIG_DIGEST)
        with self.assertRaisesRegex(publish_images.PublicationError, "different image content"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, registry)
        self.assertEqual(1, registry.pushes)

    def test_invalid_digest_output_is_rejected(self):
        registry = FakeRegistry(existing=REMOTE_INDEX)
        def runner(command, **kwargs):
            result = registry(command, **kwargs)
            if command[:4] == ["docker", "buildx", "imagetools", "inspect"] and command[-1] != "--raw":
                result.stdout = "Name: sample\nDigest: sha256:broken\n"
            return result
        with self.assertRaisesRegex(publish_images.PublicationError, "valid manifest digest"):
            publish_images.publish_image("local/app", "ghcr.io/paylink/app", SHA, runner)


if __name__ == "__main__":
    unittest.main()
