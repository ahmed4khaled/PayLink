# ADR-005 · Local delivery on approved main

**Status:** Accepted direction with implementation constraints (D42/D45); AH-CI-03 corrected locally, public deployment jobs disabled, hosted verification pending.

**Date:** 3 December 2026. **Evidence:** Requester-reported team agreement (E21).

## Context and options

| Option | Trade-off |
|---|---|
| Hosted CI and a private workflow-restricted deployment controller | Keeps public pull-request workloads off deployment infrastructure. Requires a private controller repository, protected workflow/ref, runner-group allowlist, protected environment, and recoverable versions. |
| Compose manually on a team laptop | Low setup effort and useful rehearsal. Requires human action for every change and gives weaker automated evidence. |
| Cloud VM or managed container hosting | Useful comparison for scaling, costs and risk. Adds cloud dependencies, and the brief still calls for a local demonstration. |

## Decision and consequences

Keep validation on hosted CI. AH-CI-01 adds Maven, provider-mock, OpenAPI and coverage gates while preserving the required `Build and Test` context and all-push/pull-request triggers. AH-CI-02 downloads the checksum-verified executable JAR from Maven Verify, builds the API runtime and implemented ElectroCo V1 and card-provider mock images without rebuilding Maven, starts a run-scoped Compose project, checks every versioned production migration in the artifact against successful PostgreSQL Flyway version/script rows, and verifies application readiness, PostgreSQL health, generated API docs and mock availability. It collects failure diagnostics and removes only that project; business journeys remain covered by Maven integration tests and the explicit demo command. AH-CI-03 adds serialized GHCR SHA-tag publication after required verification and records registry digests. Public deployment entry points are hard-disabled. Any future deployment must run in a private controller repository whose runner group is restricted to that repository and exact protected workflow/ref; labels and environment review alone do not isolate a public-repository runner. Before rollback, the controller must compare actual PostgreSQL Flyway versions, script identities, success states, SQL types and Flyway CRC32 checksums exactly, then re-verify after restoration. Data and state remain outside checkout; no migration reversal or database deletion is permitted. This work does not register a runner or modify branch protection, rulesets, runner settings or repository visibility. Hosted publication and live deployment remain unverified. See the deployment runbook.

Sources: brief §§3.4, 4, Phase 2 items 6–7 (pp. 10, 12–13), [team decisions](../phase2/team-decisions.md). Pending: administrator approval and implementation of the private workflow-restricted deployment controller, protected environment configuration, hosted publication verification, and local-vs-VM-vs-managed-service comparison.
