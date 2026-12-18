"""Behavioral release and rollback tests (Docker is replaced at the process boundary)."""

import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import release


SHA_A = "a" * 40
SHA_B = "b" * 40
SHA_C = "c" * 40
APP_A = "1" * 64
APP_B = "2" * 64
APP_C = "5" * 64
MOCK_A = "3" * 64
MIGRATIONS = {"V11__notifications_module.sql": "4" * 64}
CHECKSUMS = {"V11__notifications_module.sql": 101}


def manifest(sha=SHA_A, app=APP_A, migrations=None, checksums=None):
    hashes = MIGRATIONS if migrations is None else migrations
    flyway = CHECKSUMS if checksums is None and hashes == MIGRATIONS else (
        checksums if checksums is not None else {name: 102 for name in hashes}
    )
    return release.make_manifest(sha, "sha256:" + app, "sha256:" + MOCK_A, hashes, flyway)


class FakeCompose:
    instances = []
    fail_health = 0
    database_history = None
    diagnostics_failure = False
    unknown_database = False

    def __init__(self, *args, **kwargs):
        self.applied = []
        self.health_calls = 0
        self.__class__.instances.append(self)

    def apply(self, release_value, source_sha, timeout):
        self.applied.append((release_value["source_sha"], source_sha))
        self.__class__.database_history = release.expected_flyway_history(release_value)

    def run(self, *args, **kwargs):
        return ""

    def start_database(self, timeout):
        return None

    def health(self, timeout):
        self.health_calls += 1
        if self.__class__.fail_health:
            self.__class__.fail_health -= 1
            raise release.DeployError("synthetic health failure")

    def verify_empty_database(self):
        if self.__class__.database_history is not None or self.__class__.unknown_database:
            raise release.MigrationVerificationError("initial deployment database is not demonstrably empty")

    def verify_migrations(self, release_value):
        if self.__class__.unknown_database:
            raise release.MigrationVerificationError("database Flyway history is unknown")
        expected = release.expected_flyway_history(release_value)
        if self.__class__.database_history != expected:
            expected_versions = set(expected)
            actual_versions = set(self.__class__.database_history or {})
            missing = sorted(expected_versions - actual_versions)
            extra = sorted(actual_versions - expected_versions)
            if missing:
                raise release.MigrationVerificationError("database is missing expected Flyway versions")
            if extra:
                raise release.MigrationVerificationError("database has unexpected Flyway migrations")
            raise release.MigrationVerificationError("database Flyway scripts or checksums do not match")
        return self.__class__.database_history

    def diagnostics(self, secret_values=()):
        if self.__class__.diagnostics_failure:
            raise OSError("synthetic diagnostics failure")
        return {"containers": "api unhealthy", "logs": "password=[REDACTED]"}


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "state"
        self.env_file = Path(self.tmp.name) / "deploy.env"
        self.env_file.write_text("POSTGRES_DB=paylink\n", encoding="utf-8")
        self.env = patch.dict(os.environ, {
            "POSTGRES_DB": "paylink", "POSTGRES_USER": "paylink",
            "POSTGRES_PASSWORD": "test-secret", "PAYLINK_DATA_ROOT": str(self.root / "data"),
            "PAYLINK_DEPLOY_ROOT": str(self.root), "GITHUB_WORKSPACE": str(Path(self.tmp.name) / "checkout"),
        })
        self.env.start()
        FakeCompose.instances.clear()
        FakeCompose.fail_health = 0
        FakeCompose.database_history = None
        FakeCompose.diagnostics_failure = False
        FakeCompose.unknown_database = False

    def tearDown(self):
        self.env.stop()
        self.tmp.cleanup()

    def docker_ok(self, *args, **kwargs):
        class Result:
            returncode = 0
            stdout = "a" * 40
            stderr = ""
        return Result()

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_initial_deploy_and_upgrade_preserve_release_state(self, docker, identity):
        docker.side_effect = self.docker_ok
        self.assertEqual(0, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        first = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual(SHA_A, first["current"]["source_sha"])
        self.assertIsNone(first["previous"])
        self.assertEqual(0, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        second = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual(SHA_B, second["current"]["source_sha"])
        self.assertEqual(SHA_A, second["previous"]["source_sha"])
        self.assertTrue((self.root / "data").is_dir())
        self.assertFalse(list(self.root.glob("*.tmp")))

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_redeploy_same_release_keeps_distinct_previous_known_good(self, docker, identity):
        docker.side_effect = self.docker_ok
        release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1)
        release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1)
        self.assertEqual(0, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual(SHA_B, state["current"]["source_sha"])
        self.assertEqual(SHA_A, state["previous"]["source_sha"])

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_failed_pull_leaves_current_release_untouched(self, docker, identity):
        docker.side_effect = self.docker_ok
        release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1)
        docker.side_effect = __import__("subprocess").CalledProcessError(1, "docker pull")
        self.assertEqual(1, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual(SHA_A, state["current"]["source_sha"])
        self.assertEqual("not-required-current-untouched", state["last_attempt"]["rollback_result"])
        self.assertEqual([], FakeCompose.instances[-1].applied)

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_no_previous_release_and_failed_rollback_are_reported(self, docker, identity):
        docker.side_effect = self.docker_ok
        FakeCompose.fail_health = 1
        self.assertEqual(1, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual("not-available", state["last_attempt"]["rollback_result"])
        self.assertIsNone(state["current"])
        self.assertEqual("failed", state["last_attempt"]["result"])

        self.root = Path(self.tmp.name) / "second-state"
        FakeCompose.database_history = None
        FakeCompose.fail_health = 0
        self.assertEqual(0, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        FakeCompose.fail_health = 2
        self.assertEqual(1, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual("failed", state["last_attempt"]["rollback_result"])
        self.assertIn("rollback_failure", state["last_attempt"])

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_candidate_failure_rolls_back_only_after_exact_db_check(self, docker, identity):
        docker.side_effect = self.docker_ok
        self.assertEqual(0, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        FakeCompose.fail_health = 1
        self.assertEqual(1, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual(SHA_A, state["current"]["source_sha"])
        self.assertEqual("failed", state["last_attempt"]["result"])
        self.assertEqual("succeeded", state["last_attempt"]["rollback_result"])
        self.assertEqual([(SHA_B, SHA_B), (SHA_A, SHA_A)], FakeCompose.instances[-1].applied)

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_v11_to_v12_failure_blocks_automatic_and_manual_rollback_to_a(self, docker, identity):
        docker.side_effect = self.docker_ok
        release_a = manifest(SHA_A, APP_A)
        release_b = manifest(SHA_B, APP_B)
        self.assertEqual(0, release.deploy(release_a, self.root, Path("compose.yml"), self.env_file, 1))
        self.assertEqual(0, release.deploy(release_b, self.root, Path("compose.yml"), self.env_file, 1))

        extended_hashes = {**MIGRATIONS, "V12__synthetic_schema.sql": "6" * 64}
        extended_checksums = {**CHECKSUMS, "V12__synthetic_schema.sql": 202}
        release_c = manifest(SHA_C, APP_C, extended_hashes, extended_checksums)
        FakeCompose.fail_health = 1
        self.assertEqual(1, release.deploy(release_c, self.root, Path("compose.yml"), self.env_file, 1))

        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual("blocked-unsafe-schema", state["last_attempt"]["rollback_result"])
        self.assertEqual(SHA_B, state["current"]["source_sha"])
        self.assertEqual([(SHA_C, SHA_C)], FakeCompose.instances[-1].applied)
        self.assertEqual(release.expected_flyway_history(release_c), FakeCompose.database_history)
        with self.assertRaisesRegex(release.MigrationVerificationError, "unexpected Flyway migrations"):
            FakeCompose().verify_migrations(release_a)

        # Reproduce the operator's later request to restore A. It must read persistent
        # PostgreSQL state again and refuse before applying A, despite stored A/B equality.
        applies_before_manual = len(FakeCompose.instances[-1].applied)
        self.assertEqual(1, release.deploy(release_a, self.root, Path("compose.yml"), self.env_file, 1, rollback=True))
        manual_state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual("blocked-unsafe-schema", manual_state["last_attempt"]["rollback_result"])
        self.assertEqual(SHA_B, manual_state["current"]["source_sha"])
        self.assertEqual(applies_before_manual, len(FakeCompose.instances[-1].applied))
        self.assertEqual(SHA_C, manual_state["attempt_history"][-1]["source_sha"])
        self.assertEqual("failed", manual_state["attempt_history"][-1]["result"])

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_unknown_database_and_interrupted_attempt_are_preserved_and_fail_closed(self, docker, identity):
        docker.side_effect = self.docker_ok
        self.assertEqual(0, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        state_path = self.root / "release-state.json"
        state = json.loads(state_path.read_text())
        state["last_attempt"] = {"source_sha": SHA_B, "result": "in-progress"}
        release.atomic_write(state_path, state)
        FakeCompose.unknown_database = True
        self.assertEqual(1, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads(state_path.read_text())
        self.assertEqual("interrupted", state["attempt_history"][-1]["result"])
        self.assertEqual("blocked-unsafe-schema", state["last_attempt"]["rollback_result"])
        self.assertIn("unknown", state["last_attempt"]["failure"])

    @patch.object(release, "Compose", FakeCompose)
    @patch.object(release, "verify_image_identity")
    @patch.object(release.subprocess, "run")
    def test_diagnostics_failure_does_not_prevent_safe_rollback_or_replace_failure(self, docker, identity):
        docker.side_effect = self.docker_ok
        self.assertEqual(0, release.deploy(manifest(), self.root, Path("compose.yml"), self.env_file, 1))
        FakeCompose.fail_health = 1
        FakeCompose.diagnostics_failure = True
        self.assertEqual(1, release.deploy(manifest(SHA_B, APP_B), self.root, Path("compose.yml"), self.env_file, 1))
        state = json.loads((self.root / "release-state.json").read_text())
        self.assertEqual("synthetic health failure", state["last_attempt"]["failure"])
        self.assertEqual({"error": "diagnostics unavailable (OSError)"}, state["last_attempt"]["diagnostics"])
        self.assertEqual("succeeded", state["last_attempt"]["rollback_result"])
        self.assertEqual(SHA_A, state["current"]["source_sha"])

    def test_flyway_manifest_keeps_source_sha256_separate_from_flyway_checksum(self):
        content = b"SELECT 1;\r\n"
        checksum = release.flyway_checksum(content)
        self.assertEqual(release.flyway_checksum(b"SELECT 1;\n"), checksum)
        self.assertNotEqual(checksum, int.from_bytes(__import__("hashlib").sha256(content).digest()[:4], "big"))
        value = manifest(checksums={"V11__notifications_module.sql": checksum})
        self.assertIn("migration_source_sha256", value)
        self.assertIn("flyway_checksums", value)
        self.assertNotIn("migration_sha256", value)

    def test_exact_database_history_check_detects_missing_extra_failure_and_checksum_drift(self):
        expected = manifest()
        filename = "V11__notifications_module.sql"
        outputs = [
            ("11|V11__notifications_module.sql|101|t|SQL\n", None),
            ("11|V11__notifications_module.sql|101|t|SQL\n12|V12__extra.sql|202|t|SQL\n", "unexpected"),
            ("11|V11__notifications_module.sql|101|f|SQL\n", "unsuccessful"),
            ("11|V11__notifications_module.sql|999|t|SQL\n", "checksum mismatch"),
            ("12|V12__wrong.sql|101|t|SQL\n", "missing expected"),
        ]
        for rows, error in outputs:
            with self.subTest(rows=rows):
                calls = []
                environment = {"POSTGRES_DB": "release-db", "POSTGRES_USER": "release-user",
                               "POSTGRES_PASSWORD": "release-secret"}
                def runner(command, **kwargs):
                    calls.append((command, kwargs))
                    class Result:
                        returncode = 0
                        stdout = "t\n" if len(calls) == 1 else rows
                        stderr = ""
                    return Result()
                comp = release.Compose(Path("compose.yml"), "paylink-test", self.env_file,
                                       runner=runner, environment=environment)
                if error is None:
                    self.assertEqual({"11": (filename, 101)}, comp.verify_migrations(expected))
                else:
                    with self.assertRaisesRegex(release.MigrationVerificationError, error):
                        comp.verify_migrations(expected)
                self.assertEqual(2, len(calls))
                self.assertTrue(all(options["env"] is environment for _, options in calls))

    def full_manifest(self):
        value = manifest()
        value["schema"] = 2
        value["provider_images"] = {name: repo + "@sha256:" + MOCK_A
                                    for name, repo in release.PROVIDER_REPOSITORIES.items()}
        value["infrastructure_images"] = {name: repo + "@sha256:" + APP_A
                                          for name, repo in release.INFRA_REPOSITORIES.items()}
        return value

    def test_full_release_requires_all_providers_and_pinned_infrastructure(self):
        value = self.full_manifest()
        self.assertEqual(value, release.validate_manifest(value))
        del value["provider_images"]["card-provider"]
        with self.assertRaises(release.DeployError):
            release.validate_manifest(value)
        value = self.full_manifest()
        value["infrastructure_images"]["postgres"] = "postgres:17"
        with self.assertRaises(release.DeployError):
            release.validate_manifest(value)

    def test_full_release_selects_every_image_before_database_start(self):
        calls = []
        class Result:
            returncode = 0
            stdout = ""
        def runner(command, **kwargs):
            calls.append((command, kwargs))
            return Result()
        comp = release.Compose(Path("compose.full.yml"), "isolated", self.env_file, runner=runner)
        value = self.full_manifest()
        comp.select(value)
        comp.start_database(10)
        environment = calls[0][1]["env"]
        for name, image in value["provider_images"].items():
            self.assertEqual(image, environment[release.IMAGE_ENV[name]])
        self.assertEqual(value["infrastructure_images"]["postgres"], environment["POSTGRES_IMAGE"])
        self.assertEqual(value["infrastructure_images"]["rabbit"], environment["RABBITMQ_IMAGE"])

    def test_compose_operations_use_the_resolved_deployment_environment(self):
        calls = []
        environment = {"POSTGRES_DB": "release-db", "POSTGRES_USER": "release-user",
                       "POSTGRES_PASSWORD": "release-secret", "PAYLINK_API_IMAGE": "selected-release"}

        class RunnerResult:
            returncode = 0
            stdout = "password=release-secret"
            stderr = ""

        def runner(command, **kwargs):
            calls.append((command, kwargs))
            return RunnerResult()

        comp = release.Compose(Path("compose.yml"), "paylink-test", self.env_file,
                               runner=runner, environment=environment)
        comp.start_database(10)
        comp.diagnostics()

        self.assertEqual(3, len(calls))
        self.assertTrue(all(options["env"] is environment for _, options in calls))

    def test_diagnostics_redact_external_secrets_and_personal_identifiers(self):
        class RunnerResult:
            returncode = 0
            stdout = "password=hunter2 bearer abcdefghijklmnop user@example.test 01012345678\n" * 110
        comp = release.Compose(Path("compose.yml"), "paylink-test", self.env_file,
                               runner=lambda *args, **kwargs: RunnerResult())
        diagnostic = comp.diagnostics(("hunter2",))
        self.assertNotIn("hunter2", diagnostic["logs"])
        self.assertNotIn("abcdefghijklmnop", diagnostic["logs"])
        self.assertNotIn("user@example.test", diagnostic["logs"])
        self.assertNotIn("01012345678", diagnostic["logs"])
        self.assertEqual(100, len(diagnostic["logs"].splitlines()))

    def test_compose_apply_overrides_process_image_values_with_release_identity(self):
        calls = []

        class RunnerResult:
            returncode = 0
            stdout = ""
            stderr = ""

        def runner(command, **kwargs):
            calls.append((command, kwargs))
            return RunnerResult()

        release_value = {
            "application_image": "paylink-ci03/candidate-app",
            "provider_images": {"electroco-v1": "paylink-ci03/candidate-provider"},
        }
        with patch.dict(os.environ, {
            "PAYLINK_API_IMAGE": "paylink-api:ci-smoke",
            "ELECTROCO_MOCK_IMAGE": "paylink-provider:ci-smoke",
            "PAYLINK_SOURCE_SHA": "f" * 40,
            "PAYLINK_IMAGE_SOURCE": "https://example.invalid/unrelated",
        }):
            comp = release.Compose(Path("compose.yml"), "paylink-test", self.env_file, runner=runner)
            comp.apply(release_value, SHA_C, 10)

        self.assertEqual(1, len(calls))
        command, options = calls[0]
        self.assertIn("up", command)
        self.assertEqual("paylink-ci03/candidate-app", options["env"]["PAYLINK_API_IMAGE"])
        self.assertEqual("paylink-ci03/candidate-provider", options["env"]["ELECTROCO_MOCK_IMAGE"])
        self.assertEqual(SHA_C, options["env"]["PAYLINK_SOURCE_SHA"])
        self.assertEqual(release.SOURCE, options["env"]["PAYLINK_IMAGE_SOURCE"])
        self.assertIs(comp.environment, options["env"])
        self.assertEqual("paylink-ci03/candidate-app", comp.environment["PAYLINK_API_IMAGE"])
        self.assertEqual("paylink-ci03/candidate-provider", comp.environment["ELECTROCO_MOCK_IMAGE"])


if __name__ == "__main__":
    unittest.main()
