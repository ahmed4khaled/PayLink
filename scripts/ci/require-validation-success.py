"""Fail the required aggregate job unless every mandatory validation dependency passed."""

import os
import sys


REQUIRED_RESULTS = {
    "Maven Verify": "MAVEN_VERIFY_RESULT",
    "Python Provider Tests": "PYTHON_PROVIDER_TESTS_RESULT",
    "OpenAPI Validation": "OPENAPI_VALIDATION_RESULT",
    "Docker Build and Smoke Test": "DOCKER_SMOKE_RESULT",
}


def main() -> int:
    not_successful = {
        job: os.environ.get(variable, "missing")
        for job, variable in REQUIRED_RESULTS.items()
        if os.environ.get(variable) != "success"
    }
    if not_successful:
        details = ", ".join(f"{job}={result}" for job, result in not_successful.items())
        print(f"Required validation did not succeed: {details}", file=sys.stderr)
        return 1

    print("All mandatory CI validations succeeded.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
