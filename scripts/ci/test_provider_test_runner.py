"""Regression tests for the provider mock test execution guard."""

from pathlib import Path
import tempfile
import unittest

from provider_test_runner import run_provider_tests

class ProviderTestRunnerTests(unittest.TestCase):
    def run_fixture(self, files: dict[str, str]) -> int:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary) / "mocks"
            provider = root / "example"
            provider.mkdir(parents=True)
            for name, source in files.items():
                (provider / name).write_text(source, encoding="utf-8")
            return run_provider_tests(root)

    def test_no_modules_fails(self) -> None:
        self.assertNotEqual(self.run_fixture({}), 0)

    def test_zero_test_module_fails(self) -> None:
        self.assertNotEqual(self.run_fixture({"test_empty.py": "VALUE = 1\n"}), 0)

    def test_passing_test_executes(self) -> None:
        source = "import unittest\nclass T(unittest.TestCase):\n def test_pass(self): self.assertTrue(True)\n"
        self.assertEqual(self.run_fixture({"test_ok.py": source}), 0)

    def test_module_with_only_skipped_tests_fails(self) -> None:
        source = "import unittest\nclass T(unittest.TestCase):\n @unittest.skip('not exercised')\n def test_skip_one(self): pass\n @unittest.skip('not exercised')\n def test_skip_two(self): pass\n"
        self.assertNotEqual(self.run_fixture({"test_skipped.py": source}), 0)

    def test_failing_test_fails(self) -> None:
        source = "import unittest\nclass T(unittest.TestCase):\n def test_fail(self): self.fail('expected')\n"
        self.assertNotEqual(self.run_fixture({"test_fail.py": source}), 0)

    def test_import_error_fails(self) -> None:
        self.assertNotEqual(self.run_fixture({"test_broken.py": "raise RuntimeError('import failure')\n"}), 0)

if __name__ == "__main__":
    unittest.main(verbosity=2)
