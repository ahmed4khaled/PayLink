"""Real isolated Docker deployment, rollback, and persistent PostgreSQL safety scenarios.

Run after Maven has produced target/paylink-0.0.1-SNAPSHOT.jar. The CI job downloads
and checksum-verifies that artifact into the same target path before invoking this file.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import uuid
import zipfile
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts" / "deploy"))
import release  # noqa: E402


def run(command, **kwargs):
    return subprocess.run(command, check=True, text=True, capture_output=True, **kwargs)


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def local_manifest(sha: str, image: str, provider: str,
                   migration_source_sha256: dict[str, str],
                   flyway_checksums: dict[str, int]) -> dict:
    # Test-only local tags replace GHCR digests; production validation remains exercised by unit tests.
    return {"schema": 1, "source": release.SOURCE, "source_sha": sha,
            "application_image": image, "provider_images": {"electroco-v1": provider},
            "migration_source_sha256": migration_source_sha256,
            "flyway_checksums": flyway_checksums}


def next_test_migration() -> tuple[str, int]:
    _, checksums = release.migration_inventory(ROOT)
    versions = []
    for filename in checksums:
        match = release.VERSIONED_MIGRATION_RE.fullmatch(filename)
        if match:
            versions.append(int(match.group("version").replace("_", ".").split(".")[0]))
    # Choose a new major version after every production migration, including future additions.
    return f"V{max(versions) + 1}__ci03_synthetic_schema.sql", max(versions) + 1


def run_scenarios() -> None:
    run(["docker", "info", "--format", "{{.ServerVersion}}"], timeout=15)
    jar = ROOT / "target/paylink-0.0.1-SNAPSHOT.jar"
    if not jar.is_file():
        raise RuntimeError("checksum-verified target/paylink-0.0.1-SNAPSHOT.jar is missing; run Maven verify or download its artifact")

    token = os.environ.get("PAYLINK_CI03_RUN_ID", uuid.uuid4().hex[:12])
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,48}", token):
        raise RuntimeError("test run ID contains characters unsafe for isolated resource names")
    project = f"paylink-ci03-{token}"
    sha_a, sha_b, sha_c, sha_d = (letter * 40 for letter in "abcd")
    app_a, app_b, app_c, app_d = (f"paylink-ci03/{letter}-{token}" for letter in "abcd")
    mock = os.environ.get("PAYLINK_CI03_PROVIDER_IMAGE", "paylink-electroco-v1-mock:ci03")
    host_app_port, host_provider_port = free_port(), free_port()
    created_images: list[str] = []
    cleanup_failures: list[str] = []

    with tempfile.TemporaryDirectory(prefix="paylink-ci03-") as directory:
        temp = Path(directory)
        state_root = temp / "state"
        data_root = state_root / "data"
        data_root.mkdir(parents=True)
        env_file = temp / "deployment.env"
        env_file.write_text("\n".join((
            "POSTGRES_DB=paylink", "POSTGRES_USER=paylink", "POSTGRES_PASSWORD=ci03syntheticsecret",
            f"PAYLINK_API_PORT={host_app_port}", f"PAYLINK_PROVIDER_PORT={host_provider_port}",
            f"PAYLINK_DATA_ROOT={data_root.as_posix()}",
            f"PAYLINK_API_IMAGE={app_a}", f"ELECTROCO_MOCK_IMAGE={mock}",
            f"PAYLINK_SOURCE_SHA={sha_a}", f"PAYLINK_IMAGE_SOURCE={release.SOURCE}", "",
        )), encoding="utf-8")

        source_hashes, source_checksums = release.migration_inventory(ROOT)
        marker_table = f"ci03_{token.replace('-', '_')}_migration_marker"
        data_table = f"ci03_{token.replace('-', '_')}_synthetic_data"
        migration_name, migration_version = next_test_migration()

        # Build distinct app identities. Track only images created by this invocation.
        for image, sha in ((app_a, sha_a), (app_b, sha_b)):
            exists = subprocess.run(["docker", "image", "inspect", image], capture_output=True).returncode == 0
            if not exists:
                run(["docker", "build", "--tag", image,
                     "--label", f"org.opencontainers.image.source={release.SOURCE}",
                     "--label", f"org.opencontainers.image.revision={sha}", "."], cwd=ROOT, timeout=300)
                created_images.append(image)

        broken_context = temp / "broken"
        broken_context.mkdir()
        (broken_context / "Dockerfile").write_text(
            f"FROM {app_b}\nLABEL org.opencontainers.image.revision={sha_c}\nENTRYPOINT [\"sh\", \"-c\", \"exit 23\"]\n",
            encoding="utf-8")
        if subprocess.run(["docker", "image", "inspect", app_c], capture_output=True).returncode:
            run(["docker", "build", "--tag", app_c, str(broken_context)], timeout=120)
            created_images.append(app_c)

        # Add a uniquely versioned, uniquely named synthetic migration to a temporary JAR.
        migration_sql = f"CREATE TABLE {marker_table} (id text PRIMARY KEY, payload text NOT NULL);\n".encode()
        modified_jar = temp / "paylink-with-synthetic-migration.jar"
        with zipfile.ZipFile(jar) as source, zipfile.ZipFile(modified_jar, "w") as target:
            for item in source.infolist():
                target.writestr(item, source.read(item.filename))
            target.writestr(f"BOOT-INF/classes/db/migration/{migration_name}", migration_sql,
                            compress_type=zipfile.ZIP_DEFLATED)
        d_context = temp / "candidate-migrated"
        (d_context / "target").mkdir(parents=True)
        (d_context / "Dockerfile").write_text(
            "FROM eclipse-temurin:27-jre-ubi10-minimal\nWORKDIR /app\n"
            "RUN microdnf install -y curl-minimal && microdnf clean all\n"
            "COPY target/paylink-0.0.1-SNAPSHOT.jar app.jar\nEXPOSE 8080\nENTRYPOINT [\"java\", \"-jar\", \"app.jar\"]\n",
            encoding="utf-8")
        (d_context / "target/paylink-0.0.1-SNAPSHOT.jar").write_bytes(modified_jar.read_bytes())
        if subprocess.run(["docker", "image", "inspect", app_d], capture_output=True).returncode:
            run(["docker", "build", "--tag", app_d,
                 "--label", f"org.opencontainers.image.source={release.SOURCE}",
                 "--label", f"org.opencontainers.image.revision={sha_d}", str(d_context)], timeout=300)
            created_images.append(app_d)

        extended_hashes = dict(source_hashes)
        extended_checksums = dict(source_checksums)
        extended_hashes[migration_name] = hashlib.sha256(migration_sql).hexdigest()
        extended_checksums[migration_name] = release.flyway_checksum(migration_sql)

        env_patch = patch.dict(os.environ, {
            "PAYLINK_COMPOSE_PROJECT": project, "PAYLINK_DEPLOY_ROOT": str(state_root),
            "PAYLINK_DATA_ROOT": str(data_root), "GITHUB_WORKSPACE": str(ROOT),
            "PAYLINK_API_PORT": str(host_app_port), "PAYLINK_PROVIDER_PORT": str(host_provider_port),
            "POSTGRES_DB": "paylink", "POSTGRES_USER": "paylink", "POSTGRES_PASSWORD": "ci03syntheticsecret",
            # Reproduce GitHub's inherited CI variables taking precedence over --env-file.
            # A is a real healthy image so an ignored B/C manifest would silently reuse it.
            "PAYLINK_API_IMAGE": app_a, "ELECTROCO_MOCK_IMAGE": mock,
            "PAYLINK_SOURCE_SHA": sha_a, "PAYLINK_IMAGE_SOURCE": "https://example.invalid/stale-source",
        })
        real_run = subprocess.run

        def local_pull(command, *args, **kwargs):
            if len(command) > 1 and command[:2] == ["docker", "pull"]:
                return subprocess.CompletedProcess(command, 0, "local test image already built", "")
            return real_run(command, *args, **kwargs)

        compose = ["docker", "compose", "--project-name", project, "--file", str(ROOT / "deploy/compose.yml"),
                   "--env-file", str(env_file)]

        def deploy_local(value, timeout):
            with patch.object(release, "validate_manifest", side_effect=lambda item: item):
                with patch.object(release.subprocess, "run", side_effect=local_pull):
                    return release.deploy(value, state_root, ROOT / "deploy/compose.yml", env_file, timeout)

        try:
            env_patch.start()
            release_a = local_manifest(sha_a, app_a, mock, source_hashes, source_checksums)
            result = deploy_local(release_a, 150)
            if result:
                print(json.dumps(json.loads((state_root / "release-state.json").read_text()), indent=2), flush=True)
                raise RuntimeError("initial deployment failed; inspect the recorded sanitized attempt above")
            print("PASS Docker A: initial deployment from a new PostgreSQL data directory; every version/script/checksum verified", flush=True)

            run(compose + ["exec", "-T", "db", "psql", "-U", "paylink", "-d", "paylink",
                           "-v", "ON_ERROR_STOP=1", "-c",
                           f"CREATE TABLE {data_table} (id text PRIMARY KEY, value text NOT NULL); "
                           f"INSERT INTO {data_table} VALUES ('ledger-marker','preserve-me');"])
            release_b = local_manifest(sha_b, app_b, mock, source_hashes, source_checksums)
            result = deploy_local(release_b, 150)
            if result:
                print(json.dumps(json.loads((state_root / "release-state.json").read_text()), indent=2), flush=True)
                raise RuntimeError("compatible upgrade failed")
            print("PASS Docker B: compatible V11 application upgrade passed live Flyway verification", flush=True)

            marker = run(compose + ["exec", "-T", "db", "psql", "-U", "paylink", "-d", "paylink", "-At", "-c",
                                    f"SELECT value FROM {data_table} WHERE id='ledger-marker'"]).stdout.strip()
            assert marker == "preserve-me"
            print("PASS Docker C: synthetic PostgreSQL record survived compatible upgrade", flush=True)

            release_c = local_manifest(sha_c, app_c, mock, source_hashes, source_checksums)
            candidate_image_id = run(["docker", "image", "inspect", app_c, "--format", "{{.Id}}"]).stdout.strip()
            candidate_evidence = {}
            original_diagnostics = release.Compose.diagnostics

            def capture_candidate_before_rollback(instance, secret_values=()):
                if instance.project == project:
                    candidate_container = run(compose + ["ps", "--all", "--quiet", "api"]).stdout.strip()
                    assert candidate_container, "candidate C has no container evidence before rollback"
                    inspected = json.loads(run(["docker", "inspect", candidate_container]).stdout)[0]
                    candidate_evidence.update({
                        "container_id": inspected["Id"],
                        "image_tag": inspected["Config"]["Image"],
                        "image_id": inspected["Image"],
                        "entrypoint": inspected["Config"].get("Entrypoint"),
                        "command": inspected["Config"].get("Cmd"),
                        "revision": inspected["Config"].get("Labels", {}).get("org.opencontainers.image.revision"),
                        "source": inspected["Config"].get("Labels", {}).get("org.opencontainers.image.source"),
                        "status": inspected["State"]["Status"],
                        "exit_code": inspected["State"]["ExitCode"],
                        "started_at": inspected["State"]["StartedAt"],
                        "health": inspected["State"].get("Health", {}).get("Status"),
                        "restart_count": inspected.get("RestartCount", 0),
                    })
                return original_diagnostics(instance, secret_values)

            with patch.object(release.Compose, "diagnostics", capture_candidate_before_rollback):
                assert deploy_local(release_c, 60) == 1
            assert candidate_evidence["image_tag"] == app_c, candidate_evidence
            assert candidate_evidence["image_id"] == candidate_image_id, candidate_evidence
            assert candidate_evidence["entrypoint"] == ["sh", "-c", "exit 23"], candidate_evidence
            assert candidate_evidence["revision"] == sha_c, candidate_evidence
            assert candidate_evidence["source"] == release.SOURCE, candidate_evidence
            assert candidate_evidence["status"] in ("running", "restarting", "exited"), candidate_evidence
            assert candidate_evidence["health"] in ("starting", "unhealthy"), candidate_evidence
            assert candidate_evidence["exit_code"] == 23 or candidate_evidence["restart_count"] > 0, candidate_evidence
            assert candidate_evidence["started_at"] != "0001-01-01T00:00:00Z", candidate_evidence
            print("CANDIDATE_C_BEFORE_ROLLBACK=" + json.dumps(candidate_evidence, sort_keys=True), flush=True)
            state = json.loads((state_root / "release-state.json").read_text(encoding="utf-8"))
            assert state["last_attempt"]["rollback_result"] == "succeeded"
            assert state["current"]["source_sha"] == sha_b
            assert state["last_attempt"]["result"] == "failed"
            assert "Compose operation failed: up" in state["last_attempt"]["failure"]
            assert state["current"]["application_image"] == app_b
            expected_b_image_id = run(["docker", "image", "inspect", app_b, "--format", "{{.Id}}"]).stdout.strip()
            container_id = run(compose + ["ps", "-q", "api"]).stdout.strip()
            identity = run(["docker", "inspect", "--format",
                            "{{.Config.Image}} {{.Image}} {{index .Config.Labels \"org.opencontainers.image.revision\"}}",
                            container_id]).stdout.strip()
            assert identity == f"{app_b} {expected_b_image_id} {sha_b}", identity
            marker = run(compose + ["exec", "-T", "db", "psql", "-U", "paylink", "-d", "paylink", "-At", "-c",
                                    f"SELECT value FROM {data_table} WHERE id='ledger-marker'"]).stdout.strip()
            assert marker == "preserve-me"
            print("PASS Docker D: failed same-schema candidate restored exact B image and retained synthetic data", flush=True)

            # Fail C after its real Java process applies the next migration and passes readiness.
            original_health = release.Compose.health
            did_fail = {"value": False}

            def fail_after_real_health(instance, timeout):
                original_health(instance, timeout)
                if instance.project == project and not did_fail["value"]:
                    did_fail["value"] = True
                    raise release.DeployError("synthetic post-migration candidate verification failure")

            release_d = local_manifest(sha_d, app_d, mock, extended_hashes, extended_checksums)
            with patch.object(release.Compose, "health", fail_after_real_health):
                assert deploy_local(release_d, 150) == 1
            state = json.loads((state_root / "release-state.json").read_text(encoding="utf-8"))
            assert state["last_attempt"]["rollback_result"] == "blocked-unsafe-schema"
            assert state["current"]["source_sha"] == sha_b

            history = release.Compose(ROOT / "deploy/compose.yml", project, env_file)._flyway_history()
            exists, rows = history
            assert exists
            actual_synthetic = [row for row in rows if row[0] == str(migration_version)]
            assert actual_synthetic == [(str(migration_version), migration_name,
                                         release.flyway_checksum(migration_sql), True, "SQL")]
            try:
                release.Compose(ROOT / "deploy/compose.yml", project, env_file).verify_migrations(release_b)
                raise AssertionError("the V11 release unexpectedly accepted the applied synthetic migration")
            except release.MigrationVerificationError as error:
                assert "unexpected Flyway migrations" in str(error)
            print(f"PASS Docker E: real PostgreSQL applied {migration_name}; exact compatibility check detected it as unexpected", flush=True)

            # Reproduce an operator's later request to restore A. A/B metadata match, but
            # persistent PostgreSQL contains the new migration, so A must not be applied.
            with patch.object(release, "validate_manifest", side_effect=lambda item: item):
                with patch.object(release.subprocess, "run", side_effect=local_pull):
                    manual = release.deploy(release_a, state_root, ROOT / "deploy/compose.yml", env_file, 60, rollback=True)
            assert manual == 1
            manual_state = json.loads((state_root / "release-state.json").read_text(encoding="utf-8"))
            assert manual_state["last_attempt"]["rollback_result"] == "blocked-unsafe-schema"
            assert manual_state["current"]["source_sha"] == sha_b
            assert manual_state["previous"]["source_sha"] == sha_a
            migrated = run(compose + ["exec", "-T", "db", "psql", "-U", "paylink", "-d", "paylink", "-At", "-c",
                                      f"SELECT count(*) FROM {marker_table}"]).stdout.strip()
            marker = run(compose + ["exec", "-T", "db", "psql", "-U", "paylink", "-d", "paylink", "-At", "-c",
                                    f"SELECT value FROM {data_table} WHERE id='ledger-marker'"]).stdout.strip()
            assert migrated == "0" and marker == "preserve-me"
            current_container = run(compose + ["ps", "-q", "api"]).stdout.strip()
            active_identity = run(["docker", "inspect", "--format",
                                   "{{.Config.Image}} {{index .Config.Labels \"org.opencontainers.image.revision\"}}",
                                   current_container]).stdout.strip()
            assert active_identity == f"{app_d} {sha_d}", active_identity
            print("PASS Docker F: later operator rollback to A was blocked by actual V12 history; application and synthetic data remained untouched", flush=True)
        finally:
            env_patch.stop()
            down = real_run(["docker", "compose", "--project-name", project, "--file", str(ROOT / "deploy/compose.yml"),
                             "--env-file", str(env_file), "down", "--timeout", "20"],
                            capture_output=True, text=True, timeout=40)
            if down.returncode:
                cleanup_failures.append("isolated Compose project cleanup failed")
            if os.name != "nt" and state_root.exists():
                owner = f"{os.getuid()}:{os.getgid()}"
                ownership = real_run(["docker", "run", "--rm", "--user", "0:0",
                                      "--volume", f"{state_root.resolve()}:/ci03-state",
                                      "--entrypoint", "chown", "postgres:17", "-R", owner, "/ci03-state"],
                                     capture_output=True, text=True, timeout=40)
                if ownership.returncode:
                    cleanup_failures.append("temporary PostgreSQL bind-directory ownership cleanup failed")
            for image in created_images:
                exists = real_run(["docker", "image", "inspect", image], capture_output=True,
                                  text=True, timeout=15)
                if exists.returncode == 0:
                    removed = real_run(["docker", "image", "rm", image], capture_output=True,
                                       text=True, timeout=20)
                    if removed.returncode:
                        cleanup_failures.append(f"created test image cleanup failed: {image}")
        if cleanup_failures:
            raise RuntimeError("; ".join(cleanup_failures))


if __name__ == "__main__":
    try:
        run_scenarios()
    except Exception as error:
        print(f"DOCKER DEPLOYMENT SCENARIO FAILURE: {error}", file=sys.stderr)
        raise
