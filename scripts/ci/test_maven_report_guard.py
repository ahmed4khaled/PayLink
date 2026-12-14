"""Focused regressions for Maven reports, coverage scope, and the executable JAR."""

from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from maven_report_guard import verify


class MavenReportGuardTests(unittest.TestCase):
    def fixture(self, domain: str | None = "com/paylink/paylink/newowner/domain/Example",
                jar_kind: str = "valid") -> Path:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name) / "target"
        for report, names in __import__("maven_report_guard").REQUIRED.items():
            path = root / report
            path.parent.mkdir(parents=True, exist_ok=True)
            cases = "".join(f'<testcase name="{name}"/>' for name in names)
            path.write_text(f"<testsuite>{cases}</testsuite>", encoding="utf-8")
        (root / "jacoco.exec").write_bytes(b"data")
        classes = "" if domain is None else (
            f'<class name="{domain}"><counter type="LINE" covered="1" missed="0"/></class>'
        )
        report = root / "site/jacoco/jacoco.xml"
        report.parent.mkdir(parents=True, exist_ok=True)
        report.write_text(f"<report>{classes}</report>", encoding="utf-8")

        application_jar = root / "paylink-0.0.1-SNAPSHOT.jar"
        if jar_kind == "missing":
            return root
        if jar_kind == "empty":
            application_jar.touch()
            return root
        if jar_kind == "invalid":
            application_jar.write_bytes(b"not a zip archive")
            return root

        main_class = "java.lang.String" if jar_kind == "non_executable" else (
            "org.springframework.boot.loader.launch.JarLauncher"
        )
        with ZipFile(application_jar, "w") as jar:
            manifest = (
                "Manifest-Version: 1.0\r\n"
                f"Main-Class: {main_class}\r\n"
                "Start-Class: com.paylink.paylink.PaylinkApplication\r\n"
                "Spring-Boot-Version: 4.2.0\r\n\r\n"
            )
            jar.writestr("META-INF/MANIFEST.MF", manifest)
            jar.writestr("org/springframework/boot/loader/launch/JarLauncher.class", b"loader")
            jar.writestr("BOOT-INF/classes/com/paylink/paylink/PaylinkApplication.class", b"app")
            jar.writestr("BOOT-INF/lib/spring-boot-starter.jar", b"dependency")
            if jar_kind == "forbidden":
                jar.writestr("BOOT-INF/classes/com/paylink/foundationfixture/Fixture.class", b"test")
        return root

    def test_valid_nested_future_module_scope_and_executable_jar_pass(self) -> None:
        verify(self.fixture("com/paylink/paylink/owner/submodule/domain/nested/Example"))

    def test_missing_execution_data_fails(self) -> None:
        root = self.fixture()
        (root / "jacoco.exec").unlink()
        with self.assertRaises(SystemExit):
            verify(root)

    def test_empty_domain_scope_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "no analyzed domain classes"):
            verify(self.fixture(None))

    def test_domain_class_outside_gate_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "outside JaCoCo filter"):
            verify(self.fixture("com/paylink/paylink/domain/Example"))

    def test_missing_executable_jar_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "JAR was not generated"):
            verify(self.fixture(jar_kind="missing"))

    def test_empty_jar_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "JAR is empty"):
            verify(self.fixture(jar_kind="empty"))

    def test_invalid_jar_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "not a valid Spring Boot archive"):
            verify(self.fixture(jar_kind="invalid"))

    def test_non_executable_jar_fails(self) -> None:
        with self.assertRaisesRegex(SystemExit, "not executable"):
            verify(self.fixture(jar_kind="non_executable"))

    def test_forbidden_test_fixture_contents_fail(self) -> None:
        with self.assertRaisesRegex(SystemExit, "Test-only code"):
            verify(self.fixture(jar_kind="forbidden"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
