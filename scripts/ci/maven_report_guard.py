"""Verify required Maven reports, JaCoCo scope, and packaged JAR contents."""

from fnmatch import fnmatchcase
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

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

    artifacts = list(target.glob("paylink-*.jar"))
    if not artifacts:
        raise SystemExit("Application JAR was not generated")
    with ZipFile(artifacts[0]) as jar:
        forbidden = (
            "BOOT-INF/classes/db/foundation-test/", "BOOT-INF/classes/db/jpa-foundation-test/",
            "BOOT-INF/classes/com/paylink/foundationfixture/",
            "BOOT-INF/classes/com/paylink/paylink/PostgresMigrationIT.class", "BOOT-INF/lib/testcontainers",
        )
        if any(name.startswith(forbidden) for name in jar.namelist()):
            raise SystemExit("Test-only code, dependencies or migrations in the application JAR")


if __name__ == "__main__":
    verify()
