"""Regression tests for the required aggregate job result guard."""

import os
from pathlib import Path
import subprocess
import sys
import unittest


SCRIPT = Path(__file__).with_name("require-validation-success.py")
DEPENDENCIES = (
    "MAVEN_VERIFY_RESULT",
    "PYTHON_PROVIDER_TESTS_RESULT",
    "OPENAPI_VALIDATION_RESULT",
    "DOCKER_SMOKE_RESULT",
)
INVALID_RESULTS = ("failure", "cancelled", "skipped", None)


class AggregateGuardTests(unittest.TestCase):
    def execute(self, results: dict[str, str | None]) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        for key in DEPENDENCIES:
            env.pop(key, None)
        for key, result in results.items():
            if result is not None:
                env[key] = result
        return subprocess.run([sys.executable, str(SCRIPT)], env=env, capture_output=True,
                              text=True, check=False)

    def test_all_mandatory_jobs_must_succeed(self) -> None:
        result = self.execute({key: "success" for key in DEPENDENCIES})
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_failure_cancelled_skipped_or_missing_result_fails(self) -> None:
        for key in DEPENDENCIES:
            for state in INVALID_RESULTS:
                with self.subTest(dependency=key, result=state):
                    results = {dependency: "success" for dependency in DEPENDENCIES}
                    results[key] = state
                    result = self.execute(results)
                    self.assertNotEqual(result.returncode, 0, result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)
