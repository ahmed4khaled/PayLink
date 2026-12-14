"""Verify packaged production Flyway migrations against the running PostgreSQL history."""

import argparse
import csv
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile


MIGRATION_DIRECTORY = "BOOT-INF/classes/db/migration/"
VERSIONED_MIGRATION = re.compile(r"^V(?P<version>[0-9][0-9._]*)__.+\.sql$")
HISTORY_QUERY = (
    "SELECT version, script, success FROM flyway_schema_history ORDER BY installed_rank"
)


def expected_migrations(jar_path: Path) -> dict[str, str]:
    if not jar_path.is_file() or jar_path.stat().st_size == 0:
        raise ValueError(f"Verified application JAR is missing or empty: {jar_path}")
    try:
        with ZipFile(jar_path) as jar:
            names = jar.namelist()
    except (BadZipFile, OSError) as error:
        raise ValueError(f"Application artifact is not a readable JAR: {error}") from error

    expected: dict[str, str] = {}
    for entry in names:
        if not entry.startswith(MIGRATION_DIRECTORY) or entry.endswith("/"):
            continue
        filename = entry.rsplit("/", 1)[-1]
        if not filename.startswith("V") or not filename.endswith(".sql"):
            continue
        match = VERSIONED_MIGRATION.fullmatch(filename)
        if match is None:
            raise ValueError(f"Unrecognized versioned production migration filename: {filename}")
        version = match.group("version").replace("_", ".")
        if version in expected:
            raise ValueError(f"Duplicate packaged Flyway version {version}: {filename}")
        expected[version] = filename
    if not expected:
        raise ValueError(f"No versioned production migrations found in {jar_path}")
    return expected


def parse_history(csv_output: str) -> list[tuple[str, str, bool]]:
    rows: list[tuple[str, str, bool]] = []
    for fields in csv.reader(csv_output.splitlines()):
        if not fields or all(not field.strip() for field in fields):
            continue
        if len(fields) != 3:
            raise ValueError(f"Unexpected Flyway history row: {fields}")
        version, script, success = (field.strip() for field in fields)
        rows.append((version, script, success.lower() in {"t", "true", "1"}))
    return rows


def verify_history(expected: dict[str, str], rows: list[tuple[str, str, bool]]) -> None:
    if not expected:
        raise ValueError("No expected versioned migrations were supplied")
    failed = [(version, script) for version, script, success in rows if not success]
    if failed:
        details = ", ".join(f"{version}:{script}" for version, script in failed)
        raise ValueError(f"Flyway history contains failed migrations: {details}")

    successful = {(version, script) for version, script, _ in rows}
    missing = [
        f"{version}:{script}" for version, script in sorted(expected.items())
        if (version, script) not in successful
    ]
    if missing:
        raise ValueError(f"Expected packaged migrations are not successfully applied: {', '.join(missing)}")


def read_postgres_history(project: str, username: str, database: str) -> list[tuple[str, str, bool]]:
    command = [
        "docker", "compose", "-p", project, "exec", "-T", "db", "psql",
        "--username", username, "--dbname", database, "--csv", "--tuples-only",
        "--command", HISTORY_QUERY,
    ]
    result = subprocess.run(command, capture_output=True, text=True, check=False)
    if result.returncode != 0:
        detail = result.stderr.strip() or f"psql exited with status {result.returncode}"
        raise ValueError(f"Could not read Flyway schema history: {detail}")
    return parse_history(result.stdout)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, default=Path("target/paylink-0.0.1-SNAPSHOT.jar"))
    parser.add_argument("--compose-project", default=os.environ.get("COMPOSE_PROJECT_NAME"))
    parser.add_argument("--username", default=os.environ.get("POSTGRES_USER"))
    parser.add_argument("--database", default=os.environ.get("POSTGRES_DB"))
    args = parser.parse_args()
    missing = [name for name, value in (
        ("COMPOSE_PROJECT_NAME", args.compose_project),
        ("POSTGRES_USER", args.username),
        ("POSTGRES_DB", args.database),
    ) if not value]
    if missing:
        parser.error(f"missing required environment or option: {', '.join(missing)}")

    try:
        expected = expected_migrations(args.jar)
        rows = read_postgres_history(args.compose_project, args.username, args.database)
        verify_history(expected, rows)
    except (OSError, ValueError) as error:
        print(f"FLYWAY VERIFICATION FAILURE: {error}", file=sys.stderr)
        return 1

    print(f"PASS: {len(expected)} packaged versioned migrations are successfully applied:")
    for version, script in sorted(expected.items()):
        print(f"  {version}: {script}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
