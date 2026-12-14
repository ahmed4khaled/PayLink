"""Focused tests for packaged Flyway migration verification."""

from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from flyway_migration_guard import expected_migrations, parse_history, verify_history


class FlywayMigrationGuardTests(unittest.TestCase):
    def jar_fixture(self, entries: list[str] | None = None) -> Path:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        jar = Path(temporary.name) / "application.jar"
        with ZipFile(jar, "w") as archive:
            for entry in entries or [
                "BOOT-INF/classes/db/migration/V1__first.sql",
                "BOOT-INF/classes/db/migration/nested/V2_1__second.sql",
                "BOOT-INF/classes/db/foundation-test/V99__fixture.sql",
            ]:
                archive.writestr(entry, "-- fixture")
        return jar

    def test_all_expected_packaged_migrations_pass(self) -> None:
        expected = expected_migrations(self.jar_fixture())
        history = parse_history(
            '1,V1__first.sql,t\n2.1,V2_1__second.sql,true\n'
        )
        verify_history(expected, history)

    def test_missing_expected_migration_fails(self) -> None:
        expected = expected_migrations(self.jar_fixture())
        with self.assertRaisesRegex(ValueError, "2.1:V2_1__second.sql"):
            verify_history(expected, [("1", "V1__first.sql", True)])

    def test_failed_migration_fails(self) -> None:
        expected = expected_migrations(self.jar_fixture())
        history = [
            ("1", "V1__first.sql", True),
            ("2.1", "V2_1__second.sql", False),
        ]
        with self.assertRaisesRegex(ValueError, "failed migrations"):
            verify_history(expected, history)

    def test_failed_history_row_outside_expected_versioned_sql_fails(self) -> None:
        expected = expected_migrations(self.jar_fixture())
        history = [
            ("1", "V1__first.sql", True),
            ("2.1", "V2_1__second.sql", True),
            ("", "R__reference_data.sql", False),
        ]
        with self.assertRaisesRegex(ValueError, "R__reference_data.sql"):
            verify_history(expected, history)

    def test_wrong_script_for_expected_version_fails(self) -> None:
        expected = expected_migrations(self.jar_fixture())
        history = [
            ("1", "V1__first.sql", True),
            ("2.1", "V2_1__different.sql", True),
        ]
        with self.assertRaisesRegex(ValueError, "not successfully applied"):
            verify_history(expected, history)

    def test_no_packaged_versioned_migrations_fails(self) -> None:
        with self.assertRaisesRegex(ValueError, "No versioned production migrations"):
            expected_migrations(self.jar_fixture(["BOOT-INF/classes/db/migration/R__reference.sql"]))

    def test_malformed_history_row_fails(self) -> None:
        with self.assertRaisesRegex(ValueError, "Unexpected Flyway history row"):
            parse_history("1,V1__first.sql")


if __name__ == "__main__":
    unittest.main(verbosity=2)
