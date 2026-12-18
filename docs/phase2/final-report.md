# PayLink · Phase 2 final system report

18 December 2026 · Final candidate on PR #56 · The repository source and evidence folders are part of this report. This document is a submission candidate. The required teammate review, main-branch deployment and final tag still need their own evidence.

## Architecture overview

PayLink is a Spring Boot modular monolith backed by PostgreSQL. Accounts owns identity and roles. Wallet owns balanced postings and available/held balances. Catalog defines billers, input fields and fee configuration. Fraud evaluates velocity and daily exposure. Payment owns admission, idempotency, state and recovery. Integration owns provider-specific HTTP and wire formats. Notifications owns message intents, delivery attempts and retry state. Settlement stores immutable mock file evidence. Reconciliation compares explicit selected evidence and writes report findings. An application transaction binds an admitted payment, audit and wallet hold. Provider calls occur outside that transaction. Definitive success captures and definitive failure releases once. Ambiguous outcomes remain UNKNOWN with their hold.

ADRs 001–003 explain style, communication and data ownership; ADR 006 explains RabbitMQ and transactional outbox. Notifications and Reconciliation send only event IDs through durable queues. Acknowledgement follows a database transaction that records consumption and permits the effect. The Reconciliation command includes explicit provider, file IDs, window, states and run key. It cannot capture, release or refund. Its authority and daily scheduling remain pending E13/E14 decisions. An optional broker overlay runs in Compose with an isolated data volume. The preexisting database-only delivery path serves deployments that have never enabled the broker.

## Design patterns and review

The [implementation evidence](implementation-evidence.md) links the source, history, review questions, critique and resulting code for five patterns.

| Pattern | Problem and final use | Source |
|---|---|---|
| Adapter | Provider protocols differ. ElectroCo V2 normalizes signed JSON and integer piasters behind BillerAdapter. | integration/electroco |
| Strategy | Fees use fixed, percentage-minimum or tiered calculations through FeeRule.calculate. | fees/domain |
| State machine | PaymentStatus transitions restrict the lifecycle while application transactions require evidence and financial effects. | payments/domain |
| Observer | NotificationOutcomeListener records durable intents when a Payment outcome is committed. | notifications/application |
| Factory | NotificationMessageFactory constructs one customer-safe message from immutable outcomes. | notifications/domain |

The ElectroCo V2 change used PR #55's two unique commits and integration fix b792c11. Its [changed-file inventory](electroco-v2-boundary.md) shows production edits only under Integration. V2 is selectable only for the mock profile, with V1 the default. The external signature contract, replay rules, freshness and credentials remain unapproved.

## Testing, TDD and coverage

The [TDD record](implementation-evidence.md) identifies three real test-first sequences, including replay, competing wallet capture and the failed TopUpNet mock outcome. The hard-case matrix there maps HC-01 through HC-08 to automated evidence. They include idempotent replay, timeout with held funds, AquaCo refusal and release, competing spend, notification outage, duplicate callback, reconciliation mismatch and adding a mock biller through the adapter boundary. The PostgreSQL suite also checks financial rollback, agent commissions, callback identity binding and recovery races.

The final complete Maven result, JaCoCo domain coverage, Checkstyle result, Python provider tests, OpenAPI validation and Docker demo smoke are recorded in the [release report](../release-readiness/PayLink-Final-Release-Readiness-Report.md). The strict performance report contains database state checks over load cohorts. An earlier verify overlapped with benchmark work and failed in local native-memory allocation; it is excluded from pass claims. The final full verify runs alone with a bounded JVM heap.

## Performance and quality

The brief specifies 100 payments per second for one minute against mock billers and zero double charge or negative balances. It does not specify a 300-ms p95. The [strict report](../release-readiness/Strict-Performance-Validation-Report.md) counts actual PostgreSQL completion commits. The original candidate completed 4,927 in the measured minute. Profiling showed shared fee-account locking. A narrow, tested lock change completed 6,001 on one repeat. Three clean RabbitMQ/outbox repeats completed 6,019, 6,029 and 5,999 payments in their measurement windows; the mean exceeded 100/s but one run missed by one payment, so repeatable compliance is not claimed. Five-minute stress and a progressive scan are reported separately. The exact resource samples, anonymous observations, SQL, plans and JFR summaries are saved under release-readiness/performance. User-facing HTTP status and provider acknowledgement are never substituted for completion. The [quality and deployment comparison](quality-deployment.md) covers performance, availability, modifiability and three hosting choices.

## Pipeline and local deployment

The CI workflow builds, runs Checkstyle and the Java suites, enforces domain-line coverage, validates OpenAPI, tests Python mocks, builds images and starts a disposable Compose smoke project. PR #51 independently carries image publication and local deployment work. It requires its own review. A successful main-branch deployment cannot be claimed before a reviewed merge and actual run. The local demo command starts PostgreSQL, RabbitMQ, the API and mocks on private loopback ports, confirms health and tears down its own project. A rollback keeps compatible Flyway schema and both durable volumes, restores a tested image and checks health. Migration downgrades and data deletion are excluded.

## Demo and submission

The [eight-minute run sheet](demo-run-sheet.md) uses the CLI in scripts/demo.py. It registers a synthetic customer, funds by the card mock, pays ElectroCo, checks replay and balance, then sends an ordinary TopUpNet payment whose mock returns a signed failed callback after 120 seconds. It shows FAILED to REFUNDED, the RELEASE movement, two notification deliveries and the remaining available balance. A short unattended Compose smoke is recorded separately from a classroom video. The release pipeline is shown from PR checks; a main deployment is shown only after a real main run. The README gives the two local commands. The generated PDF and source package are review artifacts. No final tag or course upload is performed without approval.

## AI assistance and lessons

The [prompt log](../prompt-log.md) contains six new Phase 2 integration entries, five with rejected or fixed suggestions. One suggested client classification would have mistaken eventual completion for in-window throughput. A benchmark sampler once interrupted PostgreSQL during drain and was replaced with a finite collection loop. A shared ledger lock serialized unrelated captures and was narrowed after a failing concurrency test. A RabbitMQ test initially inherited disabled notification delivery, so it was changed to require two sent attempts. V19 added a migration while two tests still expected V18 counts. Each correction has code or run evidence. The numbers are six entries and five or more documented corrections, with no claim that those entries are separate student conversations.

## Open gates

Independent teammate review and protected-branch checks remain required for PR #56 and PR #51. ElectroCo V2 remains mock-only until an external contract is approved. E13/E14 settlement authority, completeness and revision identity remain unresolved. The pending main deployment, eight-minute recording, course PDF upload and final tag require actual execution and the user's approval to publish. These gates do not alter recorded local test or benchmark results.
