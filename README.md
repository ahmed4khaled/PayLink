# PayLink

PayLink is a payment platform project developed as part of a university year-work project.

## Project Overview

The goal of PayLink is to build a platform for managing payment operations and related services.

The Phase 2 foundation includes exact-decimal money, database migration tooling, and OpenAPI setup.
Business module contracts and the initial schema are proposals under team review.

- [Module boundaries and contracts](docs/phase2/module-contracts.md)
- [Database foundation and migration ownership](docs/phase2/database-foundation.md)
- [Team decision register](docs/phase2/team-decisions.md)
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
docker compose up --build -d
docker compose ps
curl --fail http://localhost:8080/actuator/health
```

Wait until both `paylink-db` and `paylink-api` report `healthy`. The API waits for the PostgreSQL health
check before starting. Its health check calls `/actuator/health`.
Flyway uses the configured PostgreSQL datasource and looks for approved migrations in `classpath:db/migration`.
The foundation has a test-only migration fixture. Production business migrations are pending schema approval.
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
and runs Checkstyle. Start the Docker daemon before running it. Testcontainers starts its own database.
The test suite verifies that Flyway applies its fixture once across restarts and that the default
migration location excludes the fixture.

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

GitHub Actions runs the Maven wrapper on pushes to branches and on pull requests
targeting `main` or `develop`. Pushing the `phase-1` tag also starts the workflow. CI uses Java 27 and
`./mvnw -B clean verify`. The Phase 2 workflow checks the PostgreSQL smoke tests actually ran
and passed and uploads test XML, coverage, and Checkstyle reports.

## Team

Developed collaboratively as part of the PayLink year-work project.
