# PayLink

PayLink is a payment platform project developed as part of a university year-work project.

## Project Overview

The goal of PayLink is to build a platform for managing payment operations and related services.

The Phase 2 foundation uses Spring Data JPA/Hibernate with PostgreSQL, Flyway, exact-decimal money,
and OpenAPI tooling. The AH-005A schema branch provides the initial production Flyway migrations for owner review.

- [Module boundaries and contracts](docs/phase2/module-contracts.md)
- [Database foundation and migration ownership](docs/phase2/database-foundation.md)
- [Physical schema ERD](docs/phase2/database-foundation.md#physical-erd) and [Phase 2 logical ERD](docs/phase2/database-erd.puml)
- [Team decision register](docs/phase2/team-decisions.md)
- [Student Brief traceability](docs/phase2/student-brief-traceability.md)
- [Instructor clarifications](docs/phase2/instructor-clarifications.md)
- [Ownership and roadmap](docs/phase2/development-roadmap.md)
- [Architecture decision records](docs/adr/)
- [Local deployment, verified releases, and recovery](docs/operations/deployment.md)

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

The API image uses the executable JAR produced by the Maven package build; the Docker build does not run Maven again. Compose waits for PostgreSQL and the ElectroCo V1 mock before starting the API. Check that `db`, `electroco-mock`, and `api` report `healthy`. The API health check calls `/actuator/health`. Host ports default to 5432, 8080, and 8081; set `POSTGRES_PORT`, `PAYLINK_API_PORT`, or `ELECTROCO_MOCK_PORT` in `.env` when those ports are already in use.
Flyway is the only schema manager. It uses the configured PostgreSQL data source and looks for production
migrations in `classpath:db/migration`. Hibernate validates mapped tables without creating or updating them.
Open Session in View is disabled. Versioned production migrations in `classpath:db/migration` create the schema on startup. Business JPA mappings
remain future work. The migration and JPA fixtures are exclusive to the test source set.
See the [database foundation](docs/phase2/database-foundation.md#local-verification-and-owner-review)
for the focused PostgreSQL test and migration review rules.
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
Use `clean verify` for coverage across both test phases. The foundation generates reports without a percentage gate.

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
feature branch with an open PR executes the workflow twice for a commit. `Docker Build and Smoke Test` downloads and checksum-verifies the JAR from `Maven Verify`, builds the application runtime and ElectroCo V1 mock images, then starts an isolated Compose project. It extracts every versioned production migration from that JAR and verifies each version/script has a successful PostgreSQL Flyway history row, then checks Actuator and database health, generated OpenAPI, and provider health. The application currently has no business REST controller, so this smoke job does not claim a payment or application-to-provider business flow. It collects Compose logs on failure and removes only its run-scoped project and volume. The stable `Build and Test` aggregate requires this job as well as Maven, provider, and OpenAPI validation. AH-CI-03 implements serialized publication and schema-aware deployment locally; both public deployment jobs remain hard-disabled until a private, workflow-restricted deployment controller is approved. Hosted publication and live deployment are not verified. See the [delivery plan](docs/adr/ADR-005-local-deployment.md) and [deployment runbook](docs/operations/deployment.md).

## Team

Developed collaboratively as part of the PayLink year-work project.
