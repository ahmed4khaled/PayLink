"""Build a local submission archive from the committed source and generated report PDF."""
import argparse
import subprocess
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[2]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT).decode().strip()


def package(destination):
    if git("status", "--porcelain"):
        raise RuntimeError("Commit and verify the candidate before packaging")
    commit = git("rev-parse", "HEAD")
    source = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).split(b"\0")
    report = ROOT / "target/submission/PayLink-Final-Report.pdf"
    if not report.is_file():
        raise FileNotFoundError("Render target/submission/PayLink-Final-Report.pdf first")
    entries = [(ROOT / value.decode(), "PayLink/" + value.decode().replace("\\", "/"))
               for value in source if value]
    entries.append((report, "PayLink/submission/PayLink-Final-Report.pdf"))
    note = (
        "PayLink Phase 2 submission candidate\n"
        f"Source commit: {commit}\n"
        "This archive is for local review. No final tag, PR merge, or course upload is included.\n"
    ).encode()
    destination.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(destination, "w", ZIP_DEFLATED, compresslevel=8) as archive:
        for path, name in entries:
            info = ZipInfo(name, (2026, 12, 18, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            archive.writestr(info, path.read_bytes())
        info = ZipInfo("PayLink/submission/README.txt", (2026, 12, 18, 0, 0, 0))
        info.compress_type = ZIP_DEFLATED
        info.external_attr = 0o100644 << 16
        archive.writestr(info, note)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path, nargs="?", default=ROOT / "target/submission/PayLink-Submission.zip")
    package(parser.parse_args().destination)
