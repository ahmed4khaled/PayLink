"""Run every unittest module stored in a provider mock directory."""

from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
MOCKS = ROOT / "mocks"
CHILD_RUNNER = "import sys, unittest\npattern = sys.argv[1]\nsuite = unittest.defaultTestLoader.discover('.', pattern=pattern)\nif suite.countTestCases() == 0:\n print(f'No tests discovered in {pattern}', file=sys.stderr); raise SystemExit(2)\nresult = unittest.TextTestRunner(verbosity=2).run(suite)\nif result.testsRun == 0 or result.testsRun == len(result.skipped) or not result.wasSuccessful(): raise SystemExit(1)\n"

def run_provider_tests(mocks: Path = MOCKS, python: str = sys.executable) -> int:
    modules = sorted(mocks.rglob("test*.py"))
    if not modules:
        print(f"No provider mock test modules found under {mocks}", file=sys.stderr)
        return 1
    for module in modules:
        print(f"Running provider mock tests: {module}", flush=True)
        result = subprocess.run([python, "-c", CHILD_RUNNER, module.name], cwd=module.parent, check=False)
        if result.returncode != 0:
            return result.returncode
    return 0

def main() -> int:
    return run_provider_tests()

if __name__ == "__main__":
    raise SystemExit(main())
