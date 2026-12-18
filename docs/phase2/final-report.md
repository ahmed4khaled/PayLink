# PayLink Phase 2 Final System Report

**18 December 2026 | Candidate:** PR #56, `integration/unified` | **Reviewed source checkpoint:** `6246cfe808b7818e97f5f1d95efa076e0121fee0`

This report describes repository evidence and local verification. PR #56 still requires independent teammate review and exact-head hosted checks after final publication. PR #51 is independent. This document is not a merge, deployment, course upload, or final tag.

## 1. System and architecture

PayLink is a Java 27 / Spring Boot modular monolith with PostgreSQL, versioned migrations, authenticated REST endpoints, and ElectroCo, AquaCo, and TopUpNet mock providers. Its modules own Accounts and Auth, Wallet and Ledger, Catalog, Fees, Fraud, Payment, Integration, Notifications, Settlement/Reconciliation, and Audit. Typed ports constrain module dependencies. PostgreSQL is the transaction boundary for each financial decision.

Payment first commits admission, an audit fact, and a wallet hold. The external provider call occurs after that transaction. Confirmed evidence can capture exactly once. Definitive refusal records failure and releases exactly once. An ambiguous result remains `UNKNOWN`; exhausted inquiries do not release money. Notification intents commit with a final payment outcome, while delivery retries run separately.

The Phase 2 architecture evolution uses a V19 transactional outbox and RabbitMQ overlay for Notifications and explicit Reconciliation requests. The relay publishes persistent event identifiers with broker confirms. Consumers acknowledge after their database transaction commits. Outage recovery and duplicates are tested. The original database-only mode remains for environments that never enable the broker. See [architecture evolution](../design/architecture.md), [ADR-006](../adr/ADR-006-durable-work-delivery.md), and the [evolved architecture diagram](evolved-architecture.puml).

Reconciliation accepts explicit immutable file IDs, provider, run key, window, and selected payment states. It stores reports and differences without mutating Payment or Wallet. E13/E14 leave file completeness, revisions, and authoritative missing-row interpretation unresolved. The production schedule remains disabled. ElectroCo V2 is selected only in its mock profile; V1 remains default. The V2 changed-file list is recorded in [the boundary inventory](electroco-v2-boundary.md).

## 2. Requirements and hard cases

The original Student Brief is the source of priority and target values. The complete requirement-by-requirement status is in the [final requirements matrix](../release-readiness/PayLink-Final-Requirements-Matrix.md). FR-1 and FR-3 through FR-16, FR-18, FR-20, FR-22, and FR-25 are Must requirements. FR-2, FR-17, FR-19, FR-21, FR-23, FR-24, and FR-26 are Should. FR-27 and FR-28 are Could and remain deferred. FR-26 has report-only evidence while its authoritative daily scope remains blocked. FR-2's evidence/authority policy still needs instructor confirmation.

| Hard case | Required result | Evidence and final status |
|---|---|---|
| HC-01 | Duplicate request returns its original result with one charge. | Payment admission/replay concurrency and financial-invariant suites; Pass. |
| HC-02 | ElectroCo's 12-second response becomes Unknown and holds remain. | `ElectroCoV1AdapterTests.acceptedPaymentTakingTwelveSecondsIsUncertainAtTenSecondsThenQueryable`; PostgreSQL admission recovery/exhaustion tests retain the original hold; Pass. |
| HC-03 | AquaCo refusal fails, releases, and gives a clear SMS reason. | `PaymentRestJourneyIT` verifies FAILED then REFUNDED, one RELEASE, no held balance, stable safe code, and explanatory text; Pass. |
| HC-04 | Competing spend cannot overspend the wallet. | PostgreSQL competing-admission tests and strict-load available-balance invariants; Pass. |
| HC-05 | SMS outage cannot reverse payment; three retries end undelivered. | End-to-end journey completes/captures, exhausts initial attempt plus three retries, then verifies terminal delivery failure and unchanged payment/ledger; Pass. |
| HC-06 | Duplicate TopUpNet callback is ignored and logged once. | Signed receipt identity, replay/conflict, locking, and audit regression suites; Pass for the mock contract. |
| HC-07 | Settlement listing a failed payment creates a discrepancy report. | Matcher, persistence, and broker tests; report-only with zero Payment/Wallet writes; Pass. |
| HC-08 | New biller requires Integration/configuration boundary only. | Additional registered mock adapter plus the PR #55 V2 boundary; V2 is mock-only; Pass. |

## 3. Patterns, SOLID, and AI review

Five applied patterns are Adapter (`integration`), Strategy (`fees/domain`), State (`payments/domain`), Observer (`notifications/application`), and Factory (`notifications/domain`). Their concrete problems, critique prompts, AI answers, final source mapping, and SOLID notes are in the [pattern/refactoring report](../design/design-patterns.md) and [AI review evidence](ai-code-review-evidence.md).

SRP separates transition validation, outcome processing, ledger posting, and delivery. OCP is demonstrated by adapter routing and an additional mock biller. LSP is exercised through the common provider contract. ISP and DIP appear in module-owned ports and infrastructure adapters. The AI review found one real bug: AquaCo's safe over-bill reason was filtered before the notification event. A stable PayLink code and specific SMS explanation now preserve customer clarity without exposing arbitrary provider text. This new review is explicitly identified as final-audit evidence, not a reconstructed student conversation.

**Academic evidence limit:** the Git history introduces several patterns together with their first module implementation, so no earlier executable implementation exists for them in the repository. Current audit prompts and critiques are genuine, but they do not become historical “code before” artifacts or the student's critique. The team must locate authentic original work if it exists elsewhere or confirm an accepted alternative with the instructor. Full per-pattern refactoring rubric completion is not claimed.

Three genuine TDD sequences are preserved in Git: idempotent replay (RED `a144697`, implementation `54094c8`, cleanup `7bae6f1`); independent wallet captures (`213fbf4`, `0b25d03`, `cea148c`); and the TopUpNet failure mock (`86a5a18`, `ae63ca8`, `11b630c`). The source [implementation evidence](implementation-evidence.md) gives the finding and cleanup rationale. The prompt log has at least six new Phase 2 entries and at least five rejected or corrected suggestions with reasons. It does not count today's audit prompts as student entries.

## 4. Diagrams and architecture decisions

PlantUML source diagrams include use case, domain class, bill-payment sequence, failed-payment release sequence, payment state, logical/physical ERD, and the evolved broker architecture. ADR-001 (architecture style), ADR-002 (communication), and ADR-003 (ownership) each compare options and trade-offs. ADR-006 records the transactional outbox/broker evolution, rollback, and outage policy. The one-page performance, availability, modifiability, and local/VM/managed-container comparison is [here](quality-deployment.md).

## 5. Verification, pipeline, and measured quality

Final local `mvnw.cmd -B clean verify` passed: **462 Surefire tests** and **316 Failsafe tests**, zero failures/errors, one environment-gated fixture skip, and zero Checkstyle violations. The gated domain metrics were 1,055/1,097 lines (96.17%) and 382/462 branches (82.68%); whole-production line coverage was 5,279/5,736 (92.03%). The opt-in `LocalPostmanFixtureIT` passed separately. Exact source and CI results are in the accompanying completion report.

OpenAPI validation passed 408 assertions including 76 examples and its validator regressions; two metadata/server URL warnings remain and npm reported zero vulnerabilities. Provider-mock runner and provider suites passed. The Docker demo check started PostgreSQL, RabbitMQ, API and mocks, applied all 19 versioned migrations, exercised authenticated bill payment/replay and a signed delayed failure/refund, checked exact balances and notification deliveries, and removed its own stack. The local Newman collection passed 5 requests and 11 assertions. Its fixture database held one completed payment, one HOLD and one CAPTURE, zero RELEASE, zero unbalanced/unaudited movements, 19 successful migrations, and a final EGP 397.50 available / 0.00 held balance.

CI builds, lints, tests, measures coverage, validates OpenAPI, tests mock providers, builds images, and runs disposable Compose smoke checks. PR #51 separately carries image publication and local deployment work. The local demo supports health checking and a documented rollback that retains compatible V19 schema and durable volumes. A PR check is not proof of a main deployment.

| NFR | Finding |
|---|---|
| NFR-01 correctness | All measured financial invariants were zero. Two benchmark UNKNOWNs remain held with no guessed capture/release. |
| NFR-02 performance | **Not repeatably compliant.** Clean one-minute database completion windows were 6,019, 6,029, and 5,999 (100.317, 100.483, and 99.983/s). The mean is 100.261/s, but only two of three meet 100/s. The separate five-minute run averaged 99.19/s. |
| NFR-03 resilience | Provider isolation and broker outage/recovery pass locally; this is not a production availability SLO. |
| NFR-04 modifiability | The additional biller and V2 mock boundary remain within Integration/configuration, mocks, and tests. |
| NFR-05 auditability | The strict audited repeat found 12,020/12,020 payment HOLD/CAPTURE movements linked to audit; no missing payment movement audit. |
| NFR-06 testability | The CI domain-line gate passed. Whole-production coverage and exact final JaCoCo totals appear in the completion report; do not substitute one denominator for the other. |

No new performance change was indicated by existing profiling. The 32-connection pool remained well below saturation, CPU and database activity were both substantial, and the one-short repeat does not identify a new bottleneck. No extra optimization cycle was run; no further capacity is claimed.

## 6. API, Postman, and local workflows

OpenAPI documents the REST surface and is validated in CI. Swagger UI and `/v3/api-docs` are available from the running local application. The executable Postman collection runs login, inquiry, payment, same-key replay, and owner lookup. Its opt-in Testcontainers fixture is disabled by default, restricted to loopback PostgreSQL database `paylink`, creates credentials through Account registration, and funds a newly registered wallet through the existing confirmed top-up port with an audit row. It does not expose an HTTP backdoor or mutate wallet balances directly. See [Postman instructions](../../postman/README.md).

The clean-clone README gives two commands. The demo script starts an isolated compose project, runs a successful mock payment and idempotent replay, processes a signed delayed failure, verifies the release and notification flow, then removes only its own stack.

## 7. AI lessons and open gates

AI helped generate implementation/test scaffolding and exposed coupling during review. The team corrected a throughput calculation that confused accepted with completed payments, a benchmark drain that could interrupt PostgreSQL, an over-broad shared-ledger lock, a notification test setup that could pass without delivery, and tests still assuming V18 after V19. The detailed prompt log records these outcomes and their evidence. Human judgment remains necessary for provider policies, settlement decisions, review, and the individual live discussion.

The source is a technically verified release candidate, not yet a fully evidenced course submission. Required actions remain: resolve the historical pattern before/critique evidence gap; independent PR reviews and protected approvals; formal leadership rotation confirmation; approved PR merge/deployment; the actual eight-minute video; individual discussion and live changes; course upload; and an explicitly approved final tag. PR #51 remains independent. See the [completion report](#8-final-release-record-and-remaining-academic-gates) and [submission checklist](#8-final-release-record-and-remaining-academic-gates).

## 8. Final release record and remaining academic gates

The integrated candidate preserves PR #56 as the integration spine, incorporates the two reviewed unique PR #55 ElectroCo V2 commits, and keeps PR #51 independent. V2 remains mock-profile-only; V1 is the default. V19 plus the optional RabbitMQ overlay carries durable notification and explicit reconciliation work. Reconciliation stays report-only: it records selected evidence and differences but never changes Payment, Wallet, or ledger state. E13/E14 still block authoritative file completeness/revision policy and automated daily scope. Optional FR-27/FR-28 remain deferred.

The reviewed source checkpoint before this documentation consolidation was `a94ca6c036a977df19df334560a1e8f8fc76c53f`; publication SHA and exact-head CI are recorded in the handover. Full local verification at that checkpoint passed: 462 Surefire and 316 Failsafe tests (one opt-in fixture skip), zero failures/errors, zero Checkstyle violations; domain coverage 96.17% lines and 82.68% branches, whole-production line coverage 92.03%. The loopback-only opt-in Postman fixture passed separately. Newman passed 5 requests/11 assertions; OpenAPI passed 408 assertions including 76 examples with two metadata/server URL warnings and zero npm audit vulnerabilities. Docker demo smoke passed with PostgreSQL, RabbitMQ, API and provider mocks, all 19 migrations, authenticated payment/replay and signed delayed failure/refund, balance and notification checks. These are historical successful results; this documentation-only pass does not rerun them.

The eight PlantUML source diagrams and ADR-001 through ADR-006 are retained. Swagger UI and `/v3/api-docs` are available from the running service; the executable Postman collection and opt-in fixture instructions remain at [postman/README](../../postman/README.md). TDD commit sequences and historical implementation decisions remain in [implementation evidence](implementation-evidence.md), [Student Brief traceability](student-brief-traceability.md), [team decisions](team-decisions.md), the original [prompt log](../prompt-log.md), and Git history.

The genuine current-code AI critiques are retained in [AI review evidence](ai-code-review-evidence.md). Academic limitation remains: patterns introduced together with their modules lack historical pre-pattern executable code and student-authored critique in the available repository evidence. Current audit critiques are not presented as student-authored or reconstructed history. The team must provide authentic material if it exists or obtain instructor acceptance of an alternative. The eight-minute demo guide is a run sheet; the video has not been recorded. Individual discussion/live changes, role-rotation confirmation, course upload, teammate/protected review and approvals remain human actions.

NFR-02 is **not repeatably compliant**: clean 60-second committed completion counts were 6,019, 6,029 and 5,999 (100.317, 100.483 and 99.983/s); only two of three met 100/s. The separate five-minute run averaged 99.19/s. Preserve the historical results in the [strict performance report](../release-readiness/Strict-Performance-Validation-Report.md); no further optimization or benchmark is claimed here. Two E17 records remain UNKNOWN (TopUpNet `repeat32b` row 9842 and AquaCo `repeat32c` row 16683). Neither has authoritative provider evidence. Holds remain; status 404 and absent callbacks authorize neither capture nor release. PostgreSQL recovery/exhaustion evidence confirms hold retention and recovery when authoritative status becomes available.

At the last independently inspected status, PR #51 remained open and independent at `cbdd05e033dca03c69bf55b9e36dc5379506087d`; recheck before handover. Recommended order is to review/merge PR #56 after exact-head checks and required approvals, then refresh and independently review PR #51 against updated `develop`. This is a recommendation only. No merge, close, review bypass, deployment, or final tag is authorized by this report.

Final deliverables are generated from the committed tree: `target/submission/PayLink-Final-Report.pdf` (must remain at or below 15 pages) and `target/submission/PayLink-Submission.zip`. The ZIP source commit must match the final published SHA. Human approval is still required for PR actions, deployment, course submission and the final release tag.
