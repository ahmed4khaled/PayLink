# PayLink

## Run the local payment demo

Use Java 27, Python 3.11+ and Docker Desktop with Linux containers and Compose 2.24.4+.
Run from a clean checkout with ports 27980, 27981 and 27982 free. The Maven wrapper
needs network access for its first build. In PowerShell run these two commands.

```powershell
.\mvnw.cmd -B clean verify
python scripts/demo.py
```

On Linux use ./mvnw and python3. The CLI creates an isolated PostgreSQL database,
starts the API, four mocks and RabbitMQ, signs in a generated customer, funds a wallet,
pays ElectroCo and verifies a failed TopUpNet callback and full hold release after two minutes.
The replay must return the original payment. The console shows the ledger and balances.
Press Enter at the end to remove only this demo project. Use python scripts/demo.py --check
for unattended smoke verification with a two-second callback. Performance runs use 120 seconds.

See [the broker decision](docs/adr/ADR-006-durable-work-delivery.md),
[the V2 boundary](docs/phase2/electroco-v2-boundary.md), and [performance instructions](scripts/performance/README.md).

PayLink is a payment platform project developed as part of a university year-work project.

## Project Overview

The goal of PayLink is to build a platform for managing payment operations and related services.

The Phase 2 candidate is a modular payment system using Java 27, Spring Boot, PostgreSQL, Flyway,
Hibernate validation, exact-decimal money, and OpenAPI. Production schema migrations V1-V19 are
versioned under `src/main/resources/db/migration`. Payment, Wallet, Accounts, Catalog, Fees,
Fraud, Integration, Audit, Notifications, and report-only Reconciliation have runnable source and tests.

- [Module boundaries and contracts](docs/phase2/module-contracts.md)
- [Database foundation and migration ownership](docs/phase2/database-foundation.md)
- [Physical schema ERD](docs/phase2/database-foundation.md#physical-erd) and [Phase 2 logical ERD](docs/phase2/database-erd.puml)
- [Team decision register](docs/phase2/team-decisions.md)
- [Student Brief traceability](docs/phase2/student-brief-traceability.md)
- [Instructor clarifications](docs/phase2/instructor-clarifications.md)
- [Ownership and roadmap](docs/phase2/development-roadmap.md)
- [Architecture decision records](docs/adr/)

## Development Workflow

- `main`: Stable branch.
- `develop`: Integration branch.
- `feature/*`: Branches for individual tasks.

All changes must be submitted through Pull Requests and reviewed before merging.

## DevOps Setup

### Prerequisites

- Git
- Docker Engine with the Docker Compose plugin
- Java 27 for running Maven commands locally

### Environment configuration

Copy `.env.example` to `.env` and set local PostgreSQL values in `.env`. Keep `.env` private; it is ignored by Git.
The example values are placeholders for local development only.

### Run the stack

```sh
./mvnw -B clean package
docker compose up --build --detach --wait
docker compose ps
curl --fail http://localhost:8080/actuator/health
```

The API image uses the executable JAR produced by the Maven package build; the Docker build does not run Maven again. Compose waits for PostgreSQL, ElectroCo V1, and the card provider mock before starting the API. Check that `db`, `electroco-mock`, `card-provider-mock`, and `api` report `healthy`. The API health check calls `/actuator/health`. Host ports default to 5432, 8080, 8081, and 8082; set `POSTGRES_PORT`, `PAYLINK_API_PORT`, `ELECTROCO_MOCK_PORT`, or `CARD_PROVIDER_MOCK_PORT` in `.env` when those ports are already in use. The card provider's in-network base URL and connection/response timeouts use `CARD_PROVIDER_BASE_URL`, `CARD_PROVIDER_CONNECT_TIMEOUT`, and `CARD_PROVIDER_RESPONSE_TIMEOUT`. The mock's deterministic scenario uses `CARD_MOCK_SCENARIO`; the default is `success`.
Flyway is the only schema manager. Hibernate validates mapped tables without creating or updating them,
and Open Session in View is disabled. Versioned production migrations in `classpath:db/migration` create
the schema on startup. PostgreSQL integration tests cover the business mappings and fresh/upgrade paths.
See the [database foundation](docs/phase2/database-foundation.md#local-verification-and-owner-review)
for schema ownership and migration evidence.
Local API documentation is available at `http://localhost:8080/v3/api-docs` and Swagger UI at
`http://localhost:8080/swagger-ui/index.html`.

Stop the services while keeping the named database volume:

```sh
docker compose down
```

### Build, tests, and lint

Use the Maven wrapper from the repository root:

```sh
./mvnw -B clean verify
```

`verify` builds the application, runs Surefire unit and Spring web smoke tests, runs Failsafe
`*IT` tests against disposable PostgreSQL 17 through Testcontainers, generates JaCoCo reports,
and runs Checkstyle. Start the Docker daemon before running it. Testcontainers starts its own databases.
The integration suites cover Flyway re-run safety and fixture isolation, JPA read/write and rollback,
Hibernate rejection of a missing mapped table, and a competing pessimistic lock in another transaction.
The DB-free web smoke test checks startup and generated API docs. The integration suites verify JPA itself.

To run the fast test suite or lint without a running Docker daemon:

```sh
./mvnw -B test
./mvnw -B checkstyle:check
```

On Windows, use `mvnw.cmd` in place of `./mvnw`.
Reports are generated in `target/surefire-reports`, `target/failsafe-reports`, and `target/site/jacoco`.
Use `clean verify` for coverage across both test phases. CI enforces the above-70% production domain-line gate.

For business features using TDD, keep a Red commit with a failing behavior assertion, a Green
commit with the smallest passing change, and a Refactor commit with the tests still passing.
Record the commits and evidence in the PR. Use a merge method that preserves the sequence.

### Continuous integration

GitHub Actions runs on every branch push, pull requests targeting `main` or `develop`, and the
`phase-1` tag. CI uses Java 27. The `Maven Verify` job runs `./mvnw -B clean verify` once per workflow,
including Surefire, architecture and contract tests, PostgreSQL Failsafe tests, Checkstyle, JaCoCo
reporting and the strict above-70% domain line-coverage gate across all feature-module domain packages, including nested subpackages. The JaCoCo gate measures production classes in feature-module `domain` packages, including nested domain subpackages; it does not establish coverage of all application-layer business orchestration. The Maven job checks for non-empty execution data and an analyzed domain scope. `Python Provider Tests` discovers each provider mock unittest module and requires at least one executed test per module. `OpenAPI Validation` uses pinned Redocly CLI and AJV tooling for
`docs/api/openapi.yaml`; Payment contract checks allow unrelated valid paths and operations. The stable `Build and Test` aggregate fails unless every validation job succeeds;
it remains the required GitHub status. Every-push and pull-request triggers are both retained, so a
feature branch with an open PR executes the workflow twice for a commit. `Docker Build and Smoke Test` downloads and checksum-verifies the JAR from `Maven Verify`, builds the application runtime and provider mock images, then starts an isolated Compose project. It extracts every versioned production migration from that JAR and verifies each version/script has a successful PostgreSQL Flyway history row, then checks Actuator, database health, generated OpenAPI, and provider health endpoints. The Maven PostgreSQL and HTTP integration suites verify the business payment flows. The separate `python scripts/demo.py --check` command exercises a Compose payment/replay/refund journey with RabbitMQ. CI collects Compose logs on failure and removes only its run-scoped project and volume. Approved-main local deployment remains a separate protected deployment action. See the [delivery plan](docs/adr/ADR-005-local-deployment.md).

## Team

Developed collaboratively as part of the PayLink year-work project.

## Combined payment demo

Generate local secrets and choose unused loopback ports for a disposable stack.
Set POSTGRES_DB, POSTGRES_USER, POSTGRES_PASSWORD and TOPUPNET_MOCK_CALLBACK_SECRET.
Set TOPUPNET_CALLBACK_DELAY_SECONDS=0 for the automated smoke. Build with
`./mvnw clean verify`, then use
`docker compose -f docker-compose.yml -f docker-compose.mocks.yml up --build --wait`.
Set COMPOSE_FILE to these two files (semicolon on Windows, colon on Linux)
and keep the project name and database environment consistent when running
`python scripts/ci/unified_payment_smoke.py`. The script creates test customers,
Catalog fixtures and ledger movements. Use only an isolated demo database.
The [Postman collection](postman/README.md) and [API contract](docs/api/README.md)
cover the interactive demo.

## Final academic evidence

- [Final requirements and Hard Cases](docs/release-readiness/PayLink-Final-Requirements-Matrix.md)
- [Final completion and publication status](docs/release-readiness/PayLink-Final-Completion-Report.md)
- [Architecture evolution](docs/release-readiness/PayLink-Architecture-Evolution-Report.md)
- [Patterns, SOLID, and AI critique](docs/release-readiness/PayLink-Design-Patterns-and-Refactoring-Report.md)
- [Eight-minute demo guide](docs/release-readiness/PayLink-Final-Demo-Guide.md)
- [Submission checklist](docs/release-readiness/PayLink-Final-Submission-Checklist.md)
- [Individual discussion guides](docs/release-readiness/PayLink-Individual-Discussion-Guide.md)
- [Repository hygiene audit](docs/release-readiness/PayLink-Repository-Hygiene-Report.md)
