# ADR-005 · Local delivery on approved main

**Status:** Accepted direction with implementation constraints (D42/D45). Implementation is deferred to release work.

**Date:** 3 December 2026. **Evidence:** Requester-reported team agreement (E21).

## Context and options

| Option | Trade-off |
|---|---|
| Hosted CI and a dedicated self-hosted local deployment job | Meets the automated local delivery direction and keeps untrusted PRs on hosted CI. Requires appropriate runner isolation, trusted deployment permission, secret handling and recoverable versions. |
| Compose manually on a team laptop | Low setup effort and useful rehearsal. Requires human action for every change and gives weaker automated evidence. |
| Cloud VM or managed container hosting | Useful comparison for scaling, costs and risk. Adds cloud dependencies, and the brief still calls for a local demonstration. |

## Decision and consequences

Keep validation on hosted CI. AH-CI-01 adds Maven, provider-mock, OpenAPI and coverage gates while preserving the required `Build and Test` context and all-push/pull-request triggers. AH-CI-02 is stacked on the verified AH-CI-01 feature commit `de1cfab5ab4201c05f49239821e744d2ef047bf2` and targets that feature branch while AH-CI-01 remains open. After AH-CI-01 merges, retarget AH-CI-02 to `develop` and verify it again. AH-CI-02 downloads the checksum-verified executable JAR from Maven Verify, builds the API runtime and implemented ElectroCo V1 mock images without rebuilding Maven, starts a run-scoped Compose project, checks every versioned production migration in the artifact against successful PostgreSQL Flyway version/script rows and verifies runtime readiness, collects failure diagnostics, and removes only that project. The API currently has no business REST controller; the smoke checks readiness, database health, generated API docs, and mock availability rather than a payment flow. AH-CI-03 follows only after a dedicated trusted runner is approved: after successful approved-main CI, deploy versioned app and mock images, record the running revision, retain a previous compatible image, and document rollback plus migration/backup constraints. Do not run arbitrary PR workloads on the deployment host. This revision adds no deployment job, registers no runner, and does not modify branch protection. The final report compares local against a VM and a managed container service in cost, scaling and risk.

Sources: brief §§3.4, 4, Phase 2 items 6–7 (pp. 10, 12–13), [team decisions](../phase2/team-decisions.md). Pending: approved runner host and deployment controls, image tags, rehearsed rollback and reported comparison.
