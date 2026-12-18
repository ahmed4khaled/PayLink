"""Verify required Maven reports, JaCoCo scope, and packaged JAR contents."""

from fnmatch import fnmatchcase
from pathlib import Path
from xml.etree import ElementTree
from zipfile import BadZipFile, ZipFile

REQUIRED = {
    "surefire-reports/TEST-com.paylink.paylink.PaylinkApplicationTests.xml": {
        "contextLoads", "servesOpenApiAndSwaggerUi",
    },
    "surefire-reports/TEST-com.paylink.paylink.shared.MoneyTests.xml": {
        "addsAndSubtractsExactly", "preservesPrecisionWithoutChoosingARoundingPolicy",
        "rejectsArithmeticAcrossCurrencies",
    },
    "failsafe-reports/TEST-com.paylink.paylink.PostgresMigrationIT.xml": {
        "migratesOnceAcrossApplicationRestarts", "defaultMigrationLocationExcludesTestFixture",
    },
    "failsafe-reports/TEST-com.paylink.foundationfixture.JpaFoundationIT.xml": {
        "validatesMigratedSchemaAndPersistsAcrossTransactions", "rollsBackFlushedInsert",
        "rejectsSchemaWithoutMappedTable", "pessimisticWriteLockBlocksIndependentTransactionUntilRelease",
    },
}
COVERAGE_FILTER = "com/paylink/paylink/*/domain/*"


def verify(target: Path = Path("target")) -> None:
    for report, expected in REQUIRED.items():
        suite = ElementTree.parse(target / report)
        passed = {
            case.attrib["name"] for case in suite.findall("testcase")
            if all(case.find(state) is None for state in ("failure", "error", "skipped"))
        }
        if not expected <= passed:
            raise SystemExit(f"{report}: required tests did not pass: {sorted(expected - passed)}")

    execution_data = target / "jacoco.exec"
    if not execution_data.is_file() or execution_data.stat().st_size == 0:
        raise SystemExit("JaCoCo execution data is missing or empty")

    report_path = target / "site/jacoco/jacoco.xml"
    if not report_path.is_file():
        raise SystemExit("JaCoCo did not generate its XML report")
    report = ElementTree.parse(report_path).getroot()
    domain_classes = [
        node.attrib["name"] for node in report.findall(".//class")
        if "domain" in node.attrib["name"].split("/")
    ]
    if not domain_classes:
        raise SystemExit("JaCoCo report contains no analyzed domain classes")
    outside = [name for name in domain_classes if not fnmatchcase(name, COVERAGE_FILTER)]
    if outside:
        raise SystemExit(f"Domain classes outside JaCoCo filter: {outside}")
    covered = sum(
        int(counter.attrib["covered"])
        for node in report.findall(".//class")
        if "domain" in node.attrib["name"].split("/")
        for counter in node.findall("counter[@type='LINE']")
    )
    missed = sum(
        int(counter.attrib["missed"])
        for node in report.findall(".//class")
        if "domain" in node.attrib["name"].split("/")
        for counter in node.findall("counter[@type='LINE']")
    )
    if covered + missed == 0:
        raise SystemExit("JaCoCo report contains no domain line data")

    verify_application_jar(target)


def _manifest_attributes(manifest: bytes) -> dict[str, str]:
    text = manifest.decode("utf-8")
    unfolded: list[str] = []
    for line in text.splitlines():
        if not line:
            break
        if line.startswith(" ") and unfolded:
            unfolded[-1] += line[1:]
        else:
            unfolded.append(line)
    attributes: dict[str, str] = {}
    for line in unfolded:
        key, separator, value = line.partition(":")
        if separator:
            attributes[key.strip().lower()] = value.strip()
    return attributes


def verify_application_jar(target: Path) -> None:
    application_jar = target / "paylink-0.0.1-SNAPSHOT.jar"
    if not application_jar.is_file():
        raise SystemExit(f"Application JAR was not generated: {application_jar}")
    if application_jar.stat().st_size == 0:
        raise SystemExit(f"Application JAR is empty: {application_jar}")

    try:
        with ZipFile(application_jar) as jar:
            corrupt_entry = jar.testzip()
            if corrupt_entry is not None:
                raise SystemExit(f"Application JAR has a corrupt entry: {corrupt_entry}")
            entries = set(jar.namelist())
            manifest = _manifest_attributes(jar.read("META-INF/MANIFEST.MF"))
    except SystemExit:
        raise
    except (OSError, KeyError, RuntimeError, UnicodeDecodeError, BadZipFile) as error:
        raise SystemExit(f"Application JAR is not a valid Spring Boot archive: {error}") from error

    if manifest.get("main-class") != "org.springframework.boot.loader.launch.JarLauncher":
        raise SystemExit("Application JAR is not executable: Spring Boot JarLauncher is missing")
    if manifest.get("start-class") != "com.paylink.paylink.PaylinkApplication":
        raise SystemExit("Application JAR has an unexpected or missing Spring Boot Start-Class")
    if not manifest.get("spring-boot-version"):
        raise SystemExit("Application JAR is missing Spring-Boot-Version in its manifest")
    required_entries = (
        "org/springframework/boot/loader/launch/JarLauncher.class",
        "BOOT-INF/classes/com/paylink/paylink/PaylinkApplication.class",
    )
    missing = [entry for entry in required_entries if entry not in entries]
    if missing:
        raise SystemExit(f"Application JAR is missing required executable entries: {missing}")
    if not any(entry.startswith("BOOT-INF/lib/") and entry.endswith(".jar") for entry in entries):
        raise SystemExit("Application JAR contains no nested BOOT-INF/lib dependencies")

    forbidden = (
        "BOOT-INF/classes/db/foundation-test/", "BOOT-INF/classes/db/jpa-foundation-test/",
        "BOOT-INF/classes/com/paylink/foundationfixture/",
        "BOOT-INF/classes/com/paylink/paylink/PostgresMigrationIT.class", "BOOT-INF/lib/testcontainers",
    )
    if any(name.startswith(forbidden) for name in entries):
        raise SystemExit("Test-only code, dependencies or migrations in the application JAR")


if __name__ == "__main__":
    verify()
