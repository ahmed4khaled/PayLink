# PayLink local deployment and recovery

## Windows full-stack controller (18 December 2026)

The private [PayLink-deployment controller](https://github.com/ahmed4khaled/PayLink-deployment)
now owns the `paylink-windows-docker` Windows x64 runner. The public repository has
no runner access; its legacy self-hosted jobs stay disabled. Only the repository
owner has access to the private controller. Its `main` workflow is maintained from
`deploy/controller.yml`; it has no pull-request trigger. `workflow_dispatch` first
checks, on a hosted runner, that a deploy SHA is current PayLink `main`, with a
successful trusted push CI run and image publication. Only then can Windows run.
Rollback additionally requires the exact previous healthy release in local state.

`deploy/compose.full.yml` includes API, PostgreSQL, RabbitMQ, ElectroCo, AquaCo,
TopUpNet and the card mock. All services use an internal network; only loopback
API/provider ports 38080/38081 are published. This is the academic mock deployment,
not production provider connectivity. Schema-2 manifests bind all five PayLink
images and both upstream infrastructure images by immutable digest. Hosted CI
smokes the broker and full deployment configuration before exporting the exact five
tested images. Publication uses full source-SHA tags and job-scoped `packages: write`.
Docker 29/containerd image IDs are compared to registry manifest/index digests;
classic image-store IDs are compared to config digests. A mismatched tag is never
overwritten. Push errors now retain bounded, redacted diagnostics.

Host state/configuration is `D:/Projects/PayLink/.deployment-host`, outside runner
checkouts and ignored by Git, with Windows ACL access restricted to the host user,
the local agent account and SYSTEM. The private controller's `PAYLINK_DEPLOY_ROOT`
and `PAYLINK_DEPLOY_ENV` variables select this directory and `deploy.env`. Use
`deploy/example.full.env` as the secret-free template. No populated env is uploaded.
The runner currently runs under the logged-in Docker Desktop user from
`target/deployment-host/runner`; keep that session and Docker Desktop running, and
do not clean that directory. It is not installed as a reboot-persistent service.

After reviewed/authorized merges into develop and then main, wait for successful
main publication, then dispatch `Trusted Windows deployment` in the private
controller with operation `deploy` and the exact main SHA. New GHCR mock packages
must either be public (as the API/ElectroCo packages already are), or grant the
private controller repository Actions read access in each package's settings.
The controller uses its own `GITHUB_TOKEN`; no personal access token is stored.

Deployment checks all provider health endpoints, API readiness, an authenticated
PayLink RabbitMQ connection, and the complete Flyway script/checksum history.
Release state and the associated health/migration evidence are uploaded under the
deployed SHA. There is currently no first main deployment and no previous healthy
controller release: do not claim rollback succeeded. Later rollback retains the
existing live migration-compatibility checks and never deletes database volumes.

The older sections below describe the original three-service Linux deployment
implementation and its safeguards. For this Windows host use the private
controller and full Compose file above, not the disabled public workflows.

This runbook documents the D45 direction: hosted CI verifies changes, verified images publish to GHCR, and approved pushes to protected `main` may deploy with Compose through a trusted deployment controller. Both public self-hosted deployment entry points are currently hard-disabled. Pull requests have no deployment job or deployment secrets. The required `Build and Test` context is unchanged. See [ADR-005](../../adr/ADR-005-local-deployment.md) and the [Student Brief traceability matrix](../phase2/student-brief-traceability.md).

## Release identity and workflow behavior

`Maven Verify` creates the executable JAR and SHA-256 checksum. The Docker job downloads and verifies that exact artifact, builds the app and ElectroCo V1 mock once, and smoke-tests those image IDs. On trusted pushes to `develop` or `main`, after Maven, Python, OpenAPI, and Docker validation succeed, it tags and pushes those same images with the full commit SHA. The registry's returned `sha256` digests are recorded. Deployment never uses mutable `latest`. PRs and feature-branch pushes do not publish.

Publication verifies the registry manifest's platform image config digest against Docker's local image ID. It records the registry manifest digest separately; these digests identify different objects and must not be compared directly.

The release manifest binds the source URL and full commit SHA, application and ElectroCo image digests, each source migration's SHA-256, and Flyway's separate signed CRC32 checksum. Deployment verifies the exact persistent PostgreSQL history: version, script identity, successful state, SQL type, checksum, no missing rows, and no additional rows. A source SHA-256 is never treated as a Flyway checksum. Unknown, failed, additional, missing, or mismatched database history blocks candidate deployment and every automatic or manual application rollback. A restored release is checked against PostgreSQL again after health succeeds.

```mermaid
sequenceDiagram
    participant PR as Pull request or push
    participant CI as Hosted verification jobs
    participant GHCR as GitHub Container Registry
    participant Env as Protected paylink-production environment
    participant Host as Dedicated Linux deployment host
    participant DB as Persistent PostgreSQL data
    PR->>CI: Maven, provider, OpenAPI, Docker smoke
    CI->>CI: Build once from checksum-verified JAR
    CI->>CI: Build and Test aggregate succeeds
    alt trusted push to develop or main
        CI->>GHCR: Push tested images with full SHA tags
        GHCR-->>CI: Immutable registry digests
    end
    alt approved push to main only
        CI->>Env: Request protected deployment
        Env->>Host: Run after configured environment approval
        Host->>GHCR: Pull image digests from release manifest
        Host->>DB: Flyway migration and data-preserving update
        Host->>Host: Bounded readiness, smoke, migration-history checks
        alt candidate healthy
            Host->>Host: Atomically store current and previous healthy releases
        else candidate fails and migration inventory is unchanged
            Host->>Host: Restore prior immutable app/provider images and re-check
            Host->>Host: Record candidate failure and rollback outcome separately
        else candidate fails after migration inventory changed
            Host->>Host: Block automatic app rollback and preserve database
        end
    end
```

## Trusted deployment boundary

The repository is public and has no registered Actions runners. Both self-hosted deployment entry points in these public workflows are hard-disabled with if: false. No live deployment or runner has been configured.

A runner label, job condition, branch rule, or protected environment does not isolate a self-hosted host from a workflow edited in a pull request. GitHub warns against using self-hosted runners with public repositories because fork pull requests can execute untrusted workflow code. Do not register a personal workstation or any deployment host with this public repository.

An enforceable deployment boundary requires a separate private deployment-controller repository:

1. Restrict write access to the controller repository to administrators and protect its default deployment branch.
2. Do not run pull-request workflows on the deployment runner. Permit deployment only through a reviewed controller workflow on its protected default branch.
3. Place the runner in an organization runner group that allows only the private controller repository and restricts access to the exact controller workflow on its protected ref. Do not allow public repositories to use that group.
4. Have the controller independently verify that the full source SHA has a successful push run on PayLink main, retrieve the associated GHCR digests, and validate the release manifest before deployment.
5. Put production credentials and approval rules only in the controller's protected environment. Keep the runner isolated, patched, and dedicated to that workflow.

The GHCR publisher remains in public CI and runs only on pushes to main or develop after all verification. Its packages:write token is job-scoped. A single concurrency group serializes tag checks and pushes. Administrators should limit package write access to that publisher and must not manually repoint SHA tags.

The public workflow dispatch entry point is disabled. Any future operator dispatch belongs in the private controller and must independently verify the trusted successful main run and image digests. The public workflow deployment jobs remain disabled until administrators approve the controller boundary and a reviewed integration migrates the operations into that private controller.

No controller, runner group, environment, repository setting, secret, or runner was created or changed in this correction.

## Data, configuration, and rollback

Compose data is $PAYLINK_DEPLOY_ROOT/data/postgres; state is $PAYLINK_DEPLOY_ROOT/release-state.json; host lock is $PAYLINK_DEPLOY_ROOT/deployment.lock. These persist outside checkout. State replacement is atomic and tracks last healthy current/previous manifests, source migration SHA-256 values, separate Flyway checksums, and the latest attempt. Failed attempts are carried into attempt_history; a persisted in-progress attempt is recorded as interrupted on the next operation. status reads state without changing it.

Configuration preserves the current PostgreSQL datasource, ElectroCo URL, payment timeout (`PT10S`), inquiry timeout (`PT5S`), Flyway behavior, Actuator detail suppression, and notification dispatcher default. The API/provider bind to loopback; PostgreSQL is never host-published. The private Compose network isolates service traffic.

Before any candidate update, the controller starts or checks PostgreSQL and requires its actual history to match the current known-good release exactly. After a candidate failure, automatic rollback queries the database again and applies previous app/provider images only when actual versions, script names, success flags, SQL types, and Flyway checksums exactly match that release. A later manual rollback performs the same live check against its requested previous release. If the candidate applied a new migration, the history is unknown, or any row is inconsistent, both paths stop before changing the app image. After a compatible restore, health and database history are verified again. Never reverse migrations, run Flyway clean, edit applied migrations, delete volumes, or restore an old backup over committed transactions. Exact migration compatibility does not guarantee zero downtime.

The deployment controller's host file lock serializes operations. If a process is interrupted, durable state keeps its in-progress attempt; the next operation records it as interrupted and must verify real PostgreSQL history before changing the app. An unavailable database or malformed history blocks recovery. Inspect Compose status and retain the data directory. Do not delete data/postgres or edit Flyway history.

Compose readiness is bounded to 180 seconds. PostgreSQL health executes `SELECT 1` against the configured database; `pg_isready` alone can report the temporary first-run initialization server ready before `POSTGRES_DB` exists. Deployment checks Actuator application UP, generated `/v3/api-docs`, ElectroCo `/health` over the private Compose network, and successful Flyway history through PostgreSQL. The baseline has no public payment business controller, so smoke does not claim payment or notification-provider flows. Actuator details remain hidden.

Failure diagnostics retain Compose status and at most 100 log lines after masking common secret assignments, bearer tokens, emails, and phone numbers. No database dump or env file is uploaded. Sanitization is best-effort; restrict access to the durable state directory because arbitrary application log fields may contain customer/financial data.

## Local demonstration

On an approved isolated Docker host with verified images and a private env file:

```sh
python3 scripts/deploy/release.py status --root "$PAYLINK_DEPLOY_ROOT"
python3 scripts/deploy/release.py manifest --source-sha "$SOURCE_SHA" \
  --application-digest "$APP_DIGEST" --provider-digest "$MOCK_DIGEST" > release-manifest.json
python3 scripts/deploy/release.py deploy --manifest release-manifest.json \
  --root "$PAYLINK_DEPLOY_ROOT" --env-file "$PAYLINK_DEPLOY_ENV" \
  --compose-file deploy/compose.yml --timeout 180
```

For the eight-minute demo, show initial deploy, a second SHA with unchanged migration inventory, then a controlled unhealthy candidate and restoration of the exact prior image. Verify synthetic data survives. Add a synthetic migration whose version is selected above the current production maximum, fail candidate verification after PostgreSQL applies it, and show that both automatic rollback and a later manual rollback to A are blocked by live Flyway history. The Docker scenario uses a unique Compose project, run-specific table names, and removes only images it created. Local/hosted execution results are recorded in the source-review report; no GHCR push or live deployment is performed.

## Requirement traceability and limits

| Source | Implementation/evidence |
|---|---|
| Brief §3.4/§4, Phase 2 item 6: push validation/images and approved-main deploy, health, rollback | Existing triggers and aggregate retained. Trusted `main`/`develop` publish exact tested images. Main deploy is separate. Real local Docker upgrade/rollback/data tests passed. The original Student Brief PDF was not in this worktree or Downloads, so source interpretation was checked against the repository requirements pack and D42/D45. |
| D42 | `Build and Test` remains the exact aggregate check; no branch rules changed. |
| D45 / ADR-005 | Approved-main Compose, identified versions, health and rollback implemented locally; runner not registered or activated. |
| Data safety | Persistent host bind storage; no volume deletion, Flyway clean/reversal, or old backup restoration. |
| AH-CI-02 artifact path | The checksum-verified JAR is used once; smoke-tested image IDs are SHA-tagged and deployed by registry digest. |

Do not drop existing project deliverables: five genuine pattern refactors, AI evidence, approved final tag, eight-minute demo, maximum 15-page report, VM-versus-managed-service comparison, payment flows and all other brief requirements remain required. This runbook does not waive or replace them.
