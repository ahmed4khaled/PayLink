# PayLink Final Release Readiness Report

## Current follow-up

The audit below is the earlier 18 December checkpoint. Since then the user approved incorporation of PR #55's two unique commits into PR #56 and the required broker/outbox architecture evolution. Commits d46e233 and 06f83a2 reapply the unique V2 work with provenance, and b792c11 consolidates the V2 mock adapter and signs status requests. ElectroCo V1 remains the default, with V2 explicitly mock-profile gated. The file inventory is in [ElectroCo V2 boundary](../phase2/electroco-v2-boundary.md). PR #51 remains independent.

The V19 migration and RabbitMQ overlay now carry durable Notifications and explicit, report-only Reconciliation work. RabbitWorkIT passed against real PostgreSQL and RabbitMQ, including outage/recovery, rollback and duplicate deliveries. Three clean 32-pool/300-thread benchmark repeats committed 6,019, 6,029 and 5,999 payments during the 60-second window (mean 100.261/s); one clean run was one completion short. The separate five-minute stress run averaged 99.19/s and had five UNKNOWN holds after drain. All measured financial invariants passed; ambiguous provider outcomes remain held, never guessed. See the [strict performance report](Strict-Performance-Validation-Report.md) for exact latency, timing boundaries, profiles and limitations. Final full verify, demo smoke, report/PDF/package generation, exact PR #56 SHA and hosted CI are recorded in [current publication status](#current-publication-status).

No PR has been merged or closed, no review has been bypassed, and no final tag has been created.

## Earlier audit snapshot

**Audit date:** 18 December 2026
**Candidate:** `integration/unified`, based on `origin/develop` `20557d0b3c137a5f9d06571b009a1e479e23ce7d`
**Published PR #56 source-fix commit:** `778bdc399df8521d2fd66d45ef05b07b449169c8`
**Student Brief:** `D:\Download\PayLink Year Work Project - Student Brief.pdf`, SHA-256 `72ed204ca90087cd5aa88bd239de4314bf32f244bda47adf503f13228efcdbc`

## Readiness decision

The integrated candidate is locally verified and is suitable for a reviewed consolidation PR. It is **not ready to merge or tag as the final academic release yet**. PR #56 still needs a teammate review. The source-fix commit 778bdc399df8521d2fd66d45ef05b07b449169c8 and report-only tip `8b4ddb597ff30bd11505e3e22c18dafae9653249` passed all ten hosted jobs. Its unique ElectroCo V2 changes are in PR #55, not in the candidate. The V2 signing protocol is explicitly a provisional mock contract. Reconciliation can produce report-only findings, but there is no approved, production-wired daily file scope. These gaps and the recommended PR sequence are in the [PR acceptance matrix](PayLink-PR-Acceptance-Matrix.md) and [remaining decisions](PayLink-Remaining-Decisions.md).

The user authorized source fixes, verification, commits and pushes, but has not approved merging or closing overlapping PRs. This report presents the consolidation recommendation for approval; no PR has been merged or closed.

## Corrective findings

| ID | Severity | Disposition | Evidence |
|---|---|---|---|
| F-001 | P1 | Fixed. Reconciliation reports `CONFLICTING_EVIDENCE` when a settlement lists a selected payment that PayLink marks `FAILED`. It remains report-only and does not mutate Payment or Wallet. | `ReconciliationMatcherTests`, `ReconciliationPersistenceIT`; [settlement design](../phase2/settlement-reconciliation.md) |
| F-002 | P1 | Fixed. Payment outcome notification intents persist in the outcome transaction before commit; delivery remains asynchronous. Audit/notification failure rolls the transaction back rather than losing intents after Payment commits. | `NotificationPersistenceIT`, `NotificationOutcomeListener`, `NotificationTransactions` |
| F-003 | P1 | Fixed. Demo Admin/Support provisioning is excluded under both `prod` and `production`; profile regressions cover the aliases. | `DemoPrivilegedProvisioningTests`, `DemoPrivilegedProvisioningIT` |
| F-004 | P2 | Implemented. Admins can read/update runtime payment limits through the Fraud-owned typed port and Admin REST route. V18 persists versioned values; stale edits return 409; updates and audit facts are atomic; Payment admissions see a coherent locked snapshot. | [runtime limits](../phase2/runtime-payment-limits.md), `LimitConfigurationPersistenceIT`, `SecurityRestApiIT`, `PaymentAdmissionIT` |
| F-005 | P2 | Safely blocked. Matcher/import/report persistence is available, but no production daily use case chooses authoritative files, provider completeness, window/state scope, or deterministic revision identity. The scheduler remains disabled and fails closed if enabled without its use case. | [settlement design and E13/E14](../phase2/settlement-reconciliation.md) |
| F-006 | P1 | Unresolved integration dependency. PR #55 has the unique ElectroCo V2 adapter, signer, selector, mock and tests; PR #56 does not. Its documented body-only HMAC mock contract does not authenticate method/path, freshness or replay and is not provider approval. | [PR acceptance matrix](PayLink-PR-Acceptance-Matrix.md), PR #55 |
| F-007 | P2 | Fixed in PR #51. Image publication now compares the local Docker image config digest to the remote platform child manifest's config digest, while recording the distinct manifest digest. Tests no longer equate two different OCI objects. | PR #51 at `cbdd05e033dca03c69bf55b9e36dc5379506087d` |

## Verification results

- `mvnw.cmd clean verify`: **455 Surefire tests passed**; **313 Failsafe tests, 0 failures/errors and 1 opt-in fixture skip**. The skipped `LocalPostmanFixtureIT` was then run separately against a temporary loopback-only PostgreSQL container: **1 passed**. The temporary container was stopped and removed.
- JaCoCo: **5,041 / 5,456 production lines covered (92.39%)**. The CI domain-line gate also passed. Checkstyle reported **0 violations**.
- Flyway: fresh PostgreSQL deployment of V1–V18 and upgrade-path checks passed. The V18 limit configuration has persisted defaults and constraints.
- OpenAPI: **31 paths, 33 operations**. Redocly validation, 408 contract assertions (including 76 examples), and validator regressions passed. Two existing documentation warnings remain: missing `info.license` and the placeholder `example.com` server URL.
- Provider and CI Python suites passed for ElectroCo V1, AquaCo, TopUpNet, Card and provider-runner cases. PR #51 publication tests passed (9); deployment-manifest tests passed (13); provider-runner unit tests passed (6).
- Isolated Compose runtime verification passed: API, PostgreSQL and all three biller mocks became healthy; all 18 packaged migrations applied; smoke regressions passed; authenticated ElectroCo, AquaCo and TopUpNet inquiry/payment/replay journeys completed with correct final wallet balances. The named temporary Compose project and its volume were removed. Existing developer containers were left running.
- GitHub rulesets are active: `develop` requires one approving PR review, last-push approval and `Build and Test`; `main` has those controls plus code-owner review. PR #51's exact head has green hosted checks. On audited PR #56 source-fix commit `778bdc3`, Build and Test, both Maven Verify runs, both Docker smoke runs, OpenAPI Validation and Python Provider Tests are green. PR #56 remains review-required. The later report-refresh tip `8b4ddb597ff30bd11505e3e22c18dafae9653249` also passed all ten hosted jobs, and its description records the verification and open gates.

## E17 performance evidence

The repeatable harness is [documented here](../../scripts/performance/README.md) and is opt-in against a fresh loopback-only Compose project. It uses real HTTP registration, login, inquiry and payment routes, with 1,202 BASIC accounts, balanced/audited fixture funding, 10 excluded warm-up payments, and 6,000 measured payment POSTs. Provider quote setup retried transient 502/503/504 errors at most three times; those retries are reported and are not payment retries.

| Run | Measured payment starts inside 60 s | Accepted rate | p50 / p95 / p99 | Final outcome and invariants |
|---|---:|---:|---|---|
| Baseline target run | 6,000 / 6,000 | 100.000/s | 47.0 / 2,063.0 / 2,111.4 ms | 6,000 completed; 12,000 balanced HOLD/CAPTURE movements; no missing payment audit, duplicate effect/commission, or negative customer balance |
| Audit-traced repeat | 5,999 / 6,000 (one started just after the boundary) | 99.983/s | 52.2 / 2,069.3 / 2,100.8 ms | 6,000 completed; all 12,000 payment movements had audit facts; all financial invariant counts were zero |
| Warm-up repeat | 5,999 / 6,000 (one started just after the boundary) | 99.983/s | 128.6 / 2,338.5 / 3,356.8 ms | 6,010 total completed including 10 warm-ups; all 12,020 HOLD/CAPTURE movements audited and balanced; no duplicate effects/commissions or negative customer balances |

The 100/s target was achieved exactly in the baseline. Repeats were within 0.017% of target but each had one client start after the 60-second boundary. Treat this as host scheduling jitter and limited throughput headroom: the target was demonstrated once, while repeatability at a strict 100/s threshold needs a less noisy runner or a scheduling-margin rerun. All measured and warm-up requests eventually completed. The database used the repository's default pool configuration; results are local mock-stack evidence, not production capacity claims.

## Integration and release blockers

1. Obtain the required independent review for PR #56. All ten hosted jobs passed on report-refresh tip `8b4ddb597ff30bd11505e3e22c18dafae9653249`; a later pushed commit needs a fresh check set.
2. Approve how PR #55's two unique V2 commits enter the consolidation. Retest the full candidate after that integration and record the exact change-request file boundary. Keep V2 mock-only until provider and instructor approval of the external contract and signing scheme.
3. Obtain team/instructor decisions for settlement authority/completeness (E13), file revision identity (E14), and whether any settlement conclusion can resolve an `UNKNOWN` Payment. Until then, reconciliation remains report-only and daily schedule activation remains blocked.
4. Do not mark the academic final release complete until the deferred architecture evolution, final report/demo/submission package, final tag and team review are handled. Those next-stage items were intentionally not started in this execution.

## Recommended PR consolidation

Use PR #56 as the integration spine after review. First decide the PR #55 V2 dependency and its safe provisional contract, then either incorporate its two unique commits into #56 with explicit integration-only diff review, or keep V2 as a separately reviewed follow-on after #56. Keep PR #51 independent because it is deployment/release plumbing. Only after the selected content is reviewed, hosted checks are green on exact heads, and the user approves should superseded feature PRs be closed or any PR merged. The detailed per-PR disposition and ancestry are in the [acceptance matrix](PayLink-PR-Acceptance-Matrix.md).

## Next-stage backlog

This list preserves the initial audit handoff. The authorized later execution completed the architecture evolution, report, demo run sheet and package tooling. The remaining gates and current evidence are recorded in the section below.

- Resolve E13/E14 and implement only the approved, deterministic daily reconciliation scope.
- Resolve the V2 provider/instructor contract and integration order for PR #55.
- Plan the required Notifications/Reconciliation architecture evolution and its ADR/test evidence.
- Prepare the final academic report, 8-minute demo, submission PDF and `final` tag after authorization for that phase.
- Track strict E17 headroom on a stable runner and preserve the raw generated JSON when repeating the measurement.

## Current publication status

**Final local verification:** `mvnw.cmd -B clean verify` passed on the integrated source after two Checkstyle-only line wraps. Surefire: 461 passed. Failsafe: 315 passed, 0 failures/errors and 1 environment-gated `LocalPostmanFixtureIT` skip. JaCoCo domain-line gate passed; whole-production coverage is 5,275/5,733 (92.01%). Checkstyle: 0 violations. The strict exporter tests passed (2); provider runner self-tests passed (8); provider mock suites passed (36); OpenAPI validation passed 408 assertions including 76 examples plus validator regressions (two existing metadata/server warnings, npm audit 0 vulnerabilities). `python scripts/demo.py --check` passed on a unique Compose project, applied all 19 migrations and exercised authenticated payment/replay, failed TopUpNet callback, ledger release and RabbitMQ notification delivery; its containers and volumes were removed. The classroom video was not recorded.

Three clean 32/300 benchmark repeats measured 6,019, 6,029 and 5,999 PostgreSQL completions in the target minute. Mean was 100.261/s, but the third repeat missed by one, so repeatable performance compliance is **not established**. The separate five-minute workload averaged 99.19/s. All measured financial invariants were zero except two disclosed safe UNKNOWN payments across the clean repeats; those payments retained holds after mock status 404 and received no guessed outcome. Detailed reports and exports are linked below.

PR #55's two reviewed unique ElectroCo V2 commits are incorporated in PR #56. V2 remains mock-only, V1 is the default, and the candidate's exact module boundary is in the [boundary inventory](../phase2/electroco-v2-boundary.md). RabbitMQ and transactional outbox evolution, ADR, source/test evidence, local final report, demo run sheet and submission tooling are prepared. Reconciliation remains report-only. Optional FR-27/FR-28 stay deferred. PR #51 remains independent. Independent review and fresh hosted checks on the eventual pushed SHA remain required; no protected-branch merge, PR close, main deployment, final tag or course upload was performed. The user has explicitly withheld approval for merge/close and the final release tag.
