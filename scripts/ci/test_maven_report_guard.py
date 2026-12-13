"""Focused regressions for missing JaCoCo data and incomplete domain scope."""

from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

from maven_report_guard import verify

class MavenReportGuardTests(unittest.TestCase):
    def fixture(self, domain: str = "com/paylink/paylink/newowner/domain/Example") -> Path:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name) / "target"
        for report, names in __import__("maven_report_guard").REQUIRED.items():
            path = root / report
            path.parent.mkdir(parents=True, exist_ok=True)
            cases = "".join(f'<testcase name="{name}"/>' for name in names)
            path.write_text(f'<testsuite>{cases}</testsuite>', encoding="utf-8")
        (root / "jacoco.exec").parent.mkdir(parents=True, exist_ok=True)
        (root / "jacoco.exec").write_bytes(b"data")
        classes = "" if domain is None else f'<class name="{domain}"><counter type="LINE" covered="1" missed="0"/></class>'
        report = root / "site/jacoco/jacoco.xml"
        report.parent.mkdir(parents=True, exist_ok=True)
        report.write_text(f'<report>{classes}</report>', encoding="utf-8")
        with ZipFile(root / "paylink-test.jar", "w"):
            pass
        return root

    def test_valid_nested_future_module_scope_passes(self) -> None:
        verify(self.fixture("com/paylink/paylink/owner/submodule/domain/nested/Example"))

    def test_missing_execution_data_fails(self) -> None:
        root = self.fixture()
        (root / "jacoco.exec").unlink()
        with self.assertRaises(SystemExit): verify(root)

    def test_empty_domain_scope_fails(self) -> None:
        with self.assertRaises(SystemExit): verify(self.fixture(None))

    def test_domain_class_outside_gate_fails(self) -> None:
        with self.assertRaises(SystemExit): verify(self.fixture("com/paylink/paylink/domain/Example"))

if __name__ == "__main__":
    unittest.main(verbosity=2)
