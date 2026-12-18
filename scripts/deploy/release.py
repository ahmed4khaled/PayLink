"""Deploy only a verified immutable PayLink image release with conservative rollback."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

try:
    import fcntl
except ImportError:  # Windows local behavioral tests; the production runner is Linux.
    fcntl = None
    import msvcrt

APP_REPOSITORY = "ghcr.io/ahmed4khaled/paylink"
MOCK_REPOSITORY = "ghcr.io/ahmed4khaled/paylink-electroco-v1-mock"
SOURCE = "https://github.com/ahmed4khaled/PayLink"
SHA_RE = re.compile(r"^[0-9a-f]{40}$")
DIGEST_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
PROVIDER_REPOSITORIES = {
    "electroco-v1": MOCK_REPOSITORY,
    "aquaco-v1": "ghcr.io/ahmed4khaled/paylink-aquaco-v1-mock",
    "topupnet-v1": "ghcr.io/ahmed4khaled/paylink-topupnet-v1-mock",
    "card-provider": "ghcr.io/ahmed4khaled/paylink-card-provider-mock",
}
IMAGE_ENV = {"electroco-v1": "ELECTROCO_MOCK_IMAGE", "aquaco-v1": "AQUACO_MOCK_IMAGE",
             "topupnet-v1": "TOPUPNET_MOCK_IMAGE", "card-provider": "CARD_PROVIDER_MOCK_IMAGE"}
INFRA_REPOSITORIES = {"postgres": "docker.io/library/postgres", "rabbit": "docker.io/library/rabbitmq"}
REQUIRED_CONFIG = ("POSTGRES_DB", "POSTGRES_USER", "POSTGRES_PASSWORD", "PAYLINK_DATA_ROOT")


class DeployError(RuntimeError):
    """A release or deployment operation failed safely."""


VERSIONED_MIGRATION_RE = re.compile(r"^V(?P<version>[0-9][0-9._]*)__([A-Za-z0-9_]+)\.sql$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")


class MigrationVerificationError(DeployError):
    """Persistent Flyway state is missing, unexpected, or incompatible."""


def flyway_checksum(content: bytes) -> int:
    """Return Flyway's signed CRC32 checksum over UTF-8 lines (line endings ignored)."""
    import io
    import zlib

    try:
        text = content.decode("utf-8")
    except UnicodeDecodeError as error:
        raise DeployError("Flyway migration is not valid UTF-8") from error
    if text.startswith("\ufeff"):
        text = text[1:]
    checksum = 0
    for line in io.StringIO(text, newline=None):
        checksum = zlib.crc32(line.removesuffix("\n").encode("utf-8"), checksum)
    unsigned = checksum & 0xFFFFFFFF
    return unsigned if unsigned < 0x80000000 else unsigned - 0x100000000


def migration_inventory(source_root: Path) -> tuple[dict[str, str], dict[str, int]]:
    root = source_root / "src/main/resources/db/migration"
    if not root.is_dir():
        raise DeployError("migration directory is missing")
    files = sorted(root.glob("V*__*.sql"))
    if not files:
        raise DeployError("no versioned Flyway migrations found")
    source_hashes: dict[str, str] = {}
    checksums: dict[str, int] = {}
    versions: dict[str, str] = {}
    for migration in files:
        match = VERSIONED_MIGRATION_RE.fullmatch(migration.name)
        if not match:
            raise DeployError(f"unrecognized production migration filename: {migration.name}")
        version = match.group("version").replace("_", ".")
        if version in versions:
            raise DeployError(f"duplicate Flyway version {version}: {versions[version]} and {migration.name}")
        versions[version] = migration.name
        content = migration.read_bytes()
        source_hashes[migration.name] = hashlib.sha256(content).hexdigest()
        checksums[migration.name] = flyway_checksum(content)
    return source_hashes, checksums


def expected_flyway_history(manifest: dict) -> dict[str, tuple[str, int]]:
    source_hashes = manifest.get("migration_source_sha256")
    checksums = manifest.get("flyway_checksums")
    if not isinstance(source_hashes, dict) or not isinstance(checksums, dict) \
            or not source_hashes or set(source_hashes) != set(checksums):
        raise MigrationVerificationError("release migration inventory or Flyway checksums are missing")
    expected: dict[str, tuple[str, int]] = {}
    for script, source_hash in source_hashes.items():
        match = VERSIONED_MIGRATION_RE.fullmatch(script) if isinstance(script, str) else None
        checksum = checksums[script]
        if not match or not isinstance(source_hash, str) or not SHA256_RE.fullmatch(source_hash) \
                or isinstance(checksum, bool) or not isinstance(checksum, int) \
                or checksum < -0x80000000 or checksum > 0x7FFFFFFF:
            raise MigrationVerificationError("release migration identity or Flyway checksum is invalid")
        version = match.group("version").replace("_", ".")
        if version in expected:
            raise MigrationVerificationError(f"duplicate release migration version {version}")
        expected[version] = (script, checksum)
    return expected


def make_manifest(source_sha: str, app_digest: str, mock_digest: str,
                  migration_source_sha256: dict[str, str],
                  flyway_checksums: dict[str, int]) -> dict:
    if not SHA_RE.fullmatch(source_sha):
        raise DeployError("source SHA must be a full 40-character lowercase commit SHA")
    for label, digest in (("application", app_digest), ("provider", mock_digest)):
        if not DIGEST_RE.fullmatch(digest):
            raise DeployError(f"{label} image must use an immutable sha256 digest")
    value = {
        "schema": 1,
        "source": SOURCE,
        "source_sha": source_sha,
        "application_image": f"{APP_REPOSITORY}@{app_digest}",
        "provider_images": {"electroco-v1": f"{MOCK_REPOSITORY}@{mock_digest}"},
        "migration_source_sha256": migration_source_sha256,
        "flyway_checksums": flyway_checksums,
    }
    return validate_manifest(value)


def validate_manifest(value: object) -> dict:
    if not isinstance(value, dict) or value.get("schema") not in (1, 2):
        raise DeployError("unsupported or missing release manifest")
    if value.get("source") != SOURCE or not SHA_RE.fullmatch(str(value.get("source_sha", ""))):
        raise DeployError("release source identity is invalid")
    for field, repository in (("application_image", APP_REPOSITORY),):
        image = value.get(field, "")
        if not isinstance(image, str) or not image.startswith(repository + "@sha256:"):
            raise DeployError(f"{field} must be an immutable image from {repository}")
        if not DIGEST_RE.fullmatch(image.rsplit("@", 1)[-1]):
            raise DeployError(f"{field} digest is invalid")
    providers = value.get("provider_images")
    required = set(PROVIDER_REPOSITORIES) if value["schema"] == 2 else {"electroco-v1"}
    if not isinstance(providers, dict) or set(providers) != required:
        raise DeployError("release must identify every required provider image")
    for name, image in providers.items():
        if not isinstance(image, str) or not image.startswith(PROVIDER_REPOSITORIES[name] + "@") \
                or not DIGEST_RE.fullmatch(image.rsplit("@", 1)[-1]):
            raise DeployError("provider image must use the trusted repository and immutable digest")
    if value["schema"] == 2:
        infrastructure = value.get("infrastructure_images", {})
        if set(infrastructure) != set(INFRA_REPOSITORIES):
            raise DeployError("full release requires pinned PostgreSQL and RabbitMQ images")
        for name, image in infrastructure.items():
            if not isinstance(image, str) or not image.startswith(INFRA_REPOSITORIES[name] + "@") \
                    or not DIGEST_RE.fullmatch(image.rsplit("@", 1)[-1]):
                raise DeployError("infrastructure image must use trusted repository and immutable digest")
    expected_flyway_history(value)
    return value


def load_manifest(path: Path) -> dict:
    try:
        return validate_manifest(json.loads(path.read_text(encoding="utf-8")))
    except (OSError, json.JSONDecodeError) as error:
        raise DeployError("release manifest cannot be read") from error


def validate_config(env: dict[str, str], env_file: Path) -> None:
    if not env_file.is_file():
        raise DeployError("external deployment env file is missing")
    missing = [key for key in REQUIRED_CONFIG if not env.get(key)]
    if missing:
        raise DeployError("required deployment configuration is missing: " + ", ".join(missing))
    data_root = Path(env["PAYLINK_DATA_ROOT"]).resolve()
    workspace = Path(env.get("GITHUB_WORKSPACE", "/non-existent")).resolve()
    if data_root == workspace or workspace in data_root.parents:
        raise DeployError("database storage cannot live in the ephemeral checkout")
    data_root.mkdir(mode=0o750, parents=True, exist_ok=True)


def read_env_file(path: Path) -> dict[str, str]:
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            raise DeployError("deployment env file contains an invalid entry")
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip("\"'")
    return values


def atomic_write(path: Path, value: dict) -> None:
    path.parent.mkdir(mode=0o750, parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(prefix=".release-", suffix=".tmp", dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as stream:
            json.dump(value, stream, sort_keys=True, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(name, path)
        if os.name != "nt":
            os.chmod(path, 0o600)
            directory_fd = os.open(path.parent, os.O_DIRECTORY)
            try:
                os.fsync(directory_fd)
            finally:
                os.close(directory_fd)
    finally:
        if os.path.exists(name):
            os.unlink(name)


@contextmanager
def deployment_lock(path: Path):
    path.parent.mkdir(mode=0o750, parents=True, exist_ok=True)
    with path.open("a+") as lock:
        if os.name != "nt":
            os.chmod(path, 0o600)
        if fcntl:
            fcntl.flock(lock, fcntl.LOCK_EX)
        else:
            lock.seek(0)
            msvcrt.locking(lock.fileno(), msvcrt.LK_LOCK, 1)
        try:
            yield
        finally:
            if fcntl:
                fcntl.flock(lock, fcntl.LOCK_UN)
            else:
                lock.seek(0)
                msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)


class Compose:
    def __init__(self, file: Path, project: str, env_file: Path,
                 runner: Callable = subprocess.run, environment: dict[str, str] | None = None):
        self.file, self.project, self.env_file, self.runner = file, project, env_file, runner
        self.environment = environment

    def run(self, *args: str, check: bool = True, timeout: int = 120,
            env: dict[str, str] | None = None) -> str:
        command = ["docker", "compose", "--project-name", self.project,
                   "--file", str(self.file), "--env-file", str(self.env_file), *args]
        options = {"capture_output": True, "text": True, "timeout": timeout}
        if env is None:
            env = self.environment
        if env is not None:
            options["env"] = env
        result = self.runner(command, **options)
        if check and result.returncode:
            raise DeployError("Compose operation failed: " + " ".join(args[:2]) +
                              f" (exit {result.returncode}; inspect sanitized deployment diagnostics)")
        return result.stdout.strip()

    def select(self, release: dict) -> None:
        env = (self.environment if self.environment is not None else os.environ).copy()
        env.update(read_env_file(self.env_file))
        env.update({"PAYLINK_API_IMAGE": release["application_image"],
                    "PAYLINK_SOURCE_SHA": release.get("source_sha", ""), "PAYLINK_IMAGE_SOURCE": SOURCE})
        for name, image in release["provider_images"].items():
            env[IMAGE_ENV[name]] = image
        for name, image in release.get("infrastructure_images", {}).items():
            env[{"postgres": "POSTGRES_IMAGE", "rabbit": "RABBITMQ_IMAGE"}[name]] = image
        if release.get("schema") == 2:
            env["PAYLINK_BROKER_ENABLED"] = "true"
        self.environment = env

    def apply(self, release: dict, source_sha: str, timeout: int) -> None:
        original_env_file = self.env_file
        self.select(release)
        env = (self.environment if self.environment is not None else os.environ).copy()
        env.update({"PAYLINK_API_IMAGE": release["application_image"],
                    "ELECTROCO_MOCK_IMAGE": release["provider_images"]["electroco-v1"],
                    "PAYLINK_SOURCE_SHA": source_sha, "PAYLINK_IMAGE_SOURCE": SOURCE,
                    "PAYLINK_DATA_ROOT": env["PAYLINK_DATA_ROOT"]})
        self.environment = env
        # Compose reads the external file; protected deployment env values come from the host.
        merged = tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", delete=False,
                                             dir=self.env_file.parent, prefix="compose-", suffix=".env")
        try:
            merged.write(self.env_file.read_text(encoding="utf-8"))
            for key in ("PAYLINK_API_IMAGE", "ELECTROCO_MOCK_IMAGE", "PAYLINK_SOURCE_SHA", "PAYLINK_IMAGE_SOURCE", "PAYLINK_DATA_ROOT"):
                merged.write(f"\n{key}={env[key]}")
            merged.close()
            self.env_file = Path(merged.name)
            self.run("up", "--detach", "--no-build", "--pull", "never", "--wait",
                     "--wait-timeout", str(timeout), timeout=timeout + 30, env=env)
        finally:
            self.env_file = original_env_file
            try:
                Path(merged.name).unlink()
            except FileNotFoundError:
                pass

    def health(self, timeout: int) -> dict:
        health = self.run("exec", "-T", "api", "curl", "-fsS", "http://localhost:8080/actuator/health",
                          timeout=min(timeout, 10))
        try:
            if json.loads(health).get("status") != "UP":
                raise DeployError("Actuator application readiness is not UP")
        except (json.JSONDecodeError, AttributeError) as error:
            raise DeployError("Actuator readiness returned invalid JSON") from error
        openapi = self.run("exec", "-T", "api", "curl", "-fsS", "http://localhost:8080/v3/api-docs",
                           timeout=min(timeout, 10))
        try:
            document = json.loads(openapi)
            if not isinstance(document.get("openapi"), str) or not isinstance(document.get("paths"), dict):
                raise DeployError("generated OpenAPI document is incomplete")
        except (json.JSONDecodeError, AttributeError) as error:
            raise DeployError("generated OpenAPI endpoint returned invalid JSON") from error
        provider = self.run("exec", "-T", "api", "curl", "-fsS", "http://electroco-mock:8081/health",
                            timeout=min(timeout, 10))
        try:
            if json.loads(provider).get("status") != "UP":
                raise DeployError("ElectroCo provider health is not UP")
        except (json.JSONDecodeError, AttributeError) as error:
            raise DeployError("provider health returned invalid JSON") from error

        evidence = {"api": json.loads(health), "electroco": json.loads(provider)}
        if self.environment and self.environment.get("PAYLINK_BROKER_ENABLED") == "true":
            for name, port in (("aquaco-mock", 8082), ("topupnet-mock", 8083), ("card-provider-mock", 8082)):
                result = self.run("exec", "-T", "api", "curl", "-fsS", f"http://{name}:{port}/health",
                                  timeout=min(timeout, 10))
                if json.loads(result).get("status") != "UP":
                    raise DeployError(f"{name} health is not UP")
                evidence[name] = json.loads(result)
            self.run("exec", "-T", "rabbit", "rabbitmq-diagnostics", "-q", "check_running")
            connections = self.run("exec", "-T", "rabbit", "rabbitmqctl", "-q", "list_connections", "user")
            if "paylink" not in connections.split():
                raise DeployError("no authenticated PayLink broker connection exists")
            evidence["broker"] = "running; authenticated paylink connection present"
        return evidence

    def start_database(self, timeout: int) -> None:
        self.run("up", "--detach", "--no-build", "--pull", "never", "--wait",
                 "--wait-timeout", str(timeout), "db", timeout=timeout + 30)

    def _flyway_history(self) -> tuple[bool, list[tuple[str, str, int | None, bool, str]]]:
        config = read_env_file(self.env_file)
        db = config.get("POSTGRES_DB", "paylink")
        user = config.get("POSTGRES_USER", "paylink")
        base = ["docker", "compose", "--project-name", self.project, "--file", str(self.file),
                "--env-file", str(self.env_file), "exec", "-T", "db", "psql", "-X",
                "--username", user, "--dbname", db, "-A", "-t", "-F", "|", "-P", "null=[NULL]"]
        options = {"capture_output": True, "text": True, "timeout": 15}
        if self.environment is not None:
            options["env"] = self.environment
        exists_command = base + ["-c", "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL"]
        exists_result = self.runner(exists_command, **options)
        if exists_result.returncode:
            raise MigrationVerificationError("could not verify persistent PostgreSQL Flyway history")
        exists_value = exists_result.stdout.strip().lower()
        if exists_value in ("f", "false"):
            return False, []
        if exists_value not in ("t", "true"):
            raise MigrationVerificationError("PostgreSQL returned an unknown Flyway history state")

        query = ("SELECT version, script, checksum, success, type "
                 "FROM public.flyway_schema_history ORDER BY installed_rank")
        history_result = self.runner(base + ["-c", query], **options)
        if history_result.returncode:
            raise MigrationVerificationError("could not read persistent PostgreSQL Flyway history")
        rows: list[tuple[str, str, int | None, bool, str]] = []
        for line in history_result.stdout.splitlines():
            fields = line.split("|")
            if len(fields) != 5:
                raise MigrationVerificationError("PostgreSQL returned malformed Flyway history")
            version, script, checksum_value, success_value, migration_type = fields
            if version == "[NULL]" or script == "[NULL]" or checksum_value == "[NULL]":
                checksum = None
            else:
                try:
                    checksum = int(checksum_value)
                except ValueError as error:
                    raise MigrationVerificationError("Flyway history contains an invalid checksum") from error
            rows.append((version, script, checksum, success_value.lower() in ("t", "true"), migration_type))
        return True, rows

    def verify_empty_database(self) -> None:
        exists, rows = self._flyway_history()
        if exists or rows:
            raise MigrationVerificationError("initial deployment database is not demonstrably empty")

    def verify_migrations(self, manifest: dict) -> dict[str, tuple[str, int]]:
        expected = expected_flyway_history(manifest)
        exists, rows = self._flyway_history()
        if not exists:
            raise MigrationVerificationError("database Flyway history table is missing")
        actual: dict[str, tuple[str, int]] = {}
        for version, script, checksum, success, migration_type in rows:
            if not success:
                raise MigrationVerificationError(f"database has an unsuccessful Flyway migration: {version}:{script}")
            if migration_type != "SQL" or version == "[NULL]" or checksum is None:
                raise MigrationVerificationError("database contains an unverifiable or non-SQL Flyway history row")
            if version in actual:
                raise MigrationVerificationError(f"database has duplicate Flyway version {version}")
            actual[version] = (script, checksum)
        missing = sorted(set(expected) - set(actual))
        unexpected = sorted(set(actual) - set(expected))
        if missing:
            raise MigrationVerificationError("database is missing expected Flyway versions: " + ", ".join(missing))
        if unexpected:
            details = ", ".join(f"{version}:{actual[version][0]}" for version in unexpected)
            raise MigrationVerificationError("database has unexpected Flyway migrations: " + details)
        for version, (expected_script, expected_checksum) in expected.items():
            actual_script, actual_checksum = actual[version]
            if actual_script != expected_script:
                raise MigrationVerificationError(f"Flyway script identity mismatch at version {version}")
            if actual_checksum != expected_checksum:
                raise MigrationVerificationError(f"Flyway checksum mismatch at version {version}")
        if len(rows) != len(expected):
            raise MigrationVerificationError("database Flyway history contains unexpected additional rows")
        return actual

    def diagnostics(self, secret_values: tuple[str, ...] = ()) -> dict:
        containers = self.run("ps", "--all", check=False)
        logs = self.run("logs", "--no-color", "--timestamps", check=False, timeout=20)
        logs = "\n".join(logs.splitlines()[-100:])
        for secret in secret_values:
            if secret:
                logs = logs.replace(secret, "[REDACTED]")
        logs = re.sub(r"(?i)(password|token|secret|authorization)(\s*[=:]\s*)\S+", r"\1\2[REDACTED]", logs)
        logs = re.sub(r"(?i)bearer\s+[A-Za-z0-9._~+/-]+=*", "Bearer [REDACTED]", logs)
        logs = re.sub(r"\b[\w.+-]+@[\w.-]+\.[A-Za-z]{2,}\b", "[EMAIL]", logs)
        logs = re.sub(r"(?<!\d)(?:\+?20|0)1[0125]\d{8}(?!\d)", "[PHONE]", logs)
        logs = re.sub(r"(?<!\d)\+?\d{10,15}(?!\d)", "[PHONE]", logs)
        return {"containers": containers, "logs": logs}


def verify_image_identity(image: str, source_sha: str) -> None:
    result = subprocess.run(["docker", "image", "inspect", image, "--format", "{{json .Config.Labels}}"],
                            capture_output=True, text=True, timeout=15)
    if result.returncode:
        raise DeployError("candidate image is unavailable locally after pull")
    if image.startswith(tuple(repo + "@" for repo in (APP_REPOSITORY, *PROVIDER_REPOSITORIES.values()))):
        try:
            labels = json.loads(result.stdout)
        except json.JSONDecodeError as error:
            raise DeployError("candidate image OCI labels are invalid") from error
        if labels.get("org.opencontainers.image.source") != SOURCE \
                or labels.get("org.opencontainers.image.revision") != source_sha:
            raise DeployError("candidate image OCI source/revision labels do not match the release")


def _safe_failure(error: Exception, secret_values: tuple[str, ...]) -> str:
    message = str(error)
    for secret in secret_values:
        if secret:
            message = message.replace(secret, "[REDACTED]")
    message = re.sub(r"(?i)(password|token|secret|authorization)(\s*[=:]\s*)\S+",
                     r"\1\2[REDACTED]", message)
    return message[:2000]


def deploy(manifest: dict, root: Path, compose_file: Path, env_file: Path,
           timeout: int, rollback: bool = False) -> int:
    try:
        env = os.environ.copy()
        env.update(read_env_file(env_file))
    except OSError as error:
        raise DeployError("external deployment configuration cannot be read") from error
    env["PAYLINK_DATA_ROOT"] = (root.resolve() / "data").as_posix()
    env["PAYLINK_DEPLOY_ROOT"] = str(root.resolve())
    os.environ["PAYLINK_DATA_ROOT"] = env["PAYLINK_DATA_ROOT"]
    os.environ["PAYLINK_DEPLOY_ROOT"] = env["PAYLINK_DEPLOY_ROOT"]
    validate_config(env, env_file)
    state_path = root / "release-state.json"
    project = os.environ.get("PAYLINK_COMPOSE_PROJECT", "paylink-deployment")
    if not re.fullmatch(r"[a-z0-9][a-z0-9_-]{0,62}", project):
        raise DeployError("Compose project name is invalid")
    workspace = Path(env.get("GITHUB_WORKSPACE", "/non-existent")).resolve()
    if root.resolve() == workspace or workspace in root.resolve().parents:
        raise DeployError("deployment state and data must live outside the ephemeral checkout")
    comp = Compose(compose_file, project, env_file, environment=env)
    secret_values = tuple(value for key, value in env.items()
                          if any(label in key.lower() for label in ("password", "token", "secret", "authorization")))
    with deployment_lock(root / "deployment.lock"):
        if state_path.exists():
            try:
                previous_state = json.loads(state_path.read_text(encoding="utf-8"))
            except (OSError, json.JSONDecodeError) as error:
                raise DeployError("deployment state is unreadable; refusing to touch running services") from error
            if not isinstance(previous_state, dict):
                raise DeployError("deployment state is invalid; refusing to touch running services")
        else:
            previous_state = {}
        current_value = previous_state.get("current")
        current = validate_manifest(current_value) if current_value else None
        previous_value = previous_state.get("previous")
        attempt_history = previous_state.get("attempt_history", [])
        if not isinstance(attempt_history, list):
            raise DeployError("deployment attempt history is invalid; refusing to touch running services")
        attempt_history = list(attempt_history)
        prior_attempt = previous_state.get("last_attempt")
        if isinstance(prior_attempt, dict) and prior_attempt.get("result") in ("in-progress", "failed"):
            preserved = dict(prior_attempt)
            if preserved.get("result") == "in-progress":
                preserved["result"] = "interrupted"
                preserved["interrupted_at"] = datetime.now(timezone.utc).isoformat()
            attempt_history.append(preserved)

        if rollback:
            known_good = validate_manifest(previous_value) if previous_value else None
            if not known_good:
                raise DeployError("no previous known-good release exists")
            if not manifest or manifest.get("source_sha") != known_good["source_sha"]:
                raise DeployError("requested rollback is not the previous known-good verified release")
            manifest = known_good
        else:
            manifest = validate_manifest(manifest)

        app = manifest["application_image"]
        providers = manifest["provider_images"]
        attempt = {"source_sha": manifest["source_sha"], "application_image": app,
                   "provider_images": providers, "timestamp": datetime.now(timezone.utc).isoformat(),
                   "result": "in-progress", "operation": "manual-rollback" if rollback else "deploy",
                   "migration_source_sha256": manifest["migration_source_sha256"],
                   "flyway_checksums": manifest["flyway_checksums"]}
        result_state = {"current": current, "previous": previous_value,
                        "attempt_history": attempt_history, "last_attempt": attempt}
        atomic_write(state_path, result_state)

        update_started = False
        migration_blocked = False
        try:
            if manifest.get("schema") == 2:
                if not env.get("PAYLINK_BROKER_PASSWORD") or not env.get("TOPUPNET_MOCK_CALLBACK_SECRET"):
                    raise DeployError("full deployment requires broker and callback secrets")
                # Pin images before even starting PostgreSQL; no mutable host placeholders.
                comp.select(manifest)
            for image in (app, *providers.values(), *manifest.get("infrastructure_images", {}).values()):
                subprocess.run(["docker", "pull", image], check=True, timeout=300,
                               capture_output=True, text=True)
                verify_image_identity(image, manifest["source_sha"])
            comp.start_database(timeout)
            if rollback:
                comp.verify_migrations(manifest)
            elif current is not None:
                comp.verify_migrations(current)
            else:
                comp.verify_empty_database()

            update_started = True
            comp.apply(manifest, manifest["source_sha"], timeout)
            health_evidence = comp.health(timeout)
            migrations = comp.verify_migrations(manifest)
            healthy = {**manifest, "deployed_at": datetime.now(timezone.utc).isoformat(), "result": "healthy",
                       "health_evidence": health_evidence, "verified_migration_count": len(migrations)}
            same_release = current and all(current.get(key) == manifest.get(key) for key in
                ("source_sha", "application_image", "provider_images", "infrastructure_images"))
            next_previous = current if rollback else (
                previous_value if same_release else current
            )
            atomic_write(state_path, {"current": healthy, "previous": next_previous,
                                      "attempt_history": attempt_history, "last_attempt": healthy})
            print("DEPLOYMENT_RESULT=success")
            return 0
        except Exception as failure:
            if isinstance(failure, MigrationVerificationError):
                migration_blocked = True
            try:
                diagnostics = comp.diagnostics(secret_values)
            except Exception as diagnostic_failure:
                diagnostics = {"error": f"diagnostics unavailable ({type(diagnostic_failure).__name__})"}
            attempt.update({"result": "failed", "failure": _safe_failure(failure, secret_values),
                            "diagnostics": diagnostics})
            rollback_ok = False
            rollback_failure_text = None
            if update_started and current is not None:
                try:
                    # Always compare real persistent DB history immediately before restoring old code.
                    comp.verify_migrations(current)
                    comp.run("stop", "api", check=False, timeout=15)
                    comp.apply(current, current["source_sha"], timeout)
                    comp.health(timeout)
                    comp.verify_migrations(current)
                    rollback_ok = True
                except Exception as rollback_failure:
                    if isinstance(rollback_failure, MigrationVerificationError):
                        migration_blocked = True
                    rollback_failure_text = _safe_failure(rollback_failure, secret_values)
            if not update_started:
                rollback_result = "blocked-unsafe-schema" if migration_blocked else "not-required-current-untouched"
            elif rollback_ok:
                rollback_result = "succeeded"
            elif migration_blocked:
                rollback_result = "blocked-unsafe-schema"
            elif current is None:
                rollback_result = "not-available"
            else:
                rollback_result = "failed"
            attempt["rollback_result"] = rollback_result
            if rollback_failure_text:
                attempt["rollback_failure"] = rollback_failure_text
            if update_started and rollback_ok:
                # Last-known-good state remains the same; it was re-applied and re-verified.
                result_state["current"] = current
            try:
                atomic_write(state_path, result_state)
            except Exception as state_failure:
                print(f"DEPLOYMENT_STATE_ERROR: could not persist failure state ({type(state_failure).__name__})",
                      file=sys.stderr)
            print(f"DEPLOYMENT_RESULT=failed rollback={rollback_result}", file=sys.stderr)
            return 1


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("manifest", "deploy", "rollback", "status"))
    parser.add_argument("--source-sha")
    parser.add_argument("--application-digest")
    parser.add_argument("--provider-digest")
    parser.add_argument("--manifest", type=Path)
    parser.add_argument("--source-root", type=Path, default=Path.cwd())
    parser.add_argument("--root", type=Path, default=Path(os.getenv("PAYLINK_DEPLOY_ROOT", "/var/lib/paylink-deploy")))
    parser.add_argument("--compose-file", type=Path, default=Path("deploy/compose.yml"))
    parser.add_argument("--env-file", type=Path, default=Path(os.getenv("PAYLINK_DEPLOY_ENV", "/etc/paylink/deploy.env")))
    parser.add_argument("--timeout", type=int, default=180)
    args = parser.parse_args()
    try:
        if args.action == "manifest":
            source_hashes, flyway_checksums = migration_inventory(args.source_root)
            manifest = make_manifest(args.source_sha or "", args.application_digest or "",
                                     args.provider_digest or "", source_hashes, flyway_checksums)
            print(json.dumps(manifest, sort_keys=True))
            return 0
        if args.action == "status":
            state = args.root / "release-state.json"
            print(state.read_text(encoding="utf-8") if state.exists() else '{"current":null}')
            return 0
        manifest = load_manifest(args.manifest) if args.manifest else None
        if manifest is None:
            raise DeployError("a validated release manifest is required")
        return deploy(manifest, args.root, args.compose_file.resolve(), args.env_file,
                      args.timeout, rollback=args.action == "rollback")
    except (DeployError, OSError, json.JSONDecodeError, subprocess.SubprocessError) as error:
        print(f"DEPLOYMENT_ERROR: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
