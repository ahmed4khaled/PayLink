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

Keep validation on hosted CI. Future image builds accompany the required push workflow. After successful approved main CI, deploy versioned app and mock images to a dedicated trusted local Compose runner. Gate on health, record the running revision, retain a previous compatible image and document rollback plus migration/backup constraints. Do not run arbitrary PR workloads on the deployment host. This revision does not add a deployment job, register a runner, or modify branch protection. The final report compares local against a VM and a managed container service in cost, scaling and risk.

Sources: brief §§3.4, 4, Phase 2 items 6–7 (pp. 10, 12–13), [team decisions](../phase2/team-decisions.md). Pending: approved runner host and deployment controls, image tags, rehearsed rollback and reported comparison.
