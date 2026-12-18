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

Keep validation on hosted CI. AH-CI-01 adds Maven, provider-mock, OpenAPI and coverage gates while preserving the required `Build and Test` context and all-push/pull-request triggers. AH-CI-02 downloads the checksum-verified executable JAR from Maven Verify, builds the API runtime and implemented mock images without rebuilding Maven, starts a run-scoped Compose project, checks every versioned production migration in the artifact against successful PostgreSQL Flyway version/script rows and verifies runtime readiness, collects failure diagnostics, and removes only that project. Its Docker smoke scope remains readiness, database, generated API docs, migrations and mock availability; Maven and explicit demo verification cover business journeys. AH-CI-03 follows only after a dedicated trusted runner is approved: after successful approved-main CI, deploy versioned app and mock images, record the running revision, retain a previous compatible image, and document rollback plus migration/backup constraints. Do not run arbitrary PR workloads on the deployment host. This ADR is the 3 December architecture decision, not evidence of a later deployment. Current run and PR status is recorded in `docs/release-readiness/PayLink-Final-Completion-Report.md`.

Sources: brief §§3.4, 4, Phase 2 items 6–7 (pp. 10, 12–13), [team decisions](../phase2/team-decisions.md). Pending: approved runner host and deployment controls, image tags, rehearsed rollback and reported comparison.
