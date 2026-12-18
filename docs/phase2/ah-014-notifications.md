# AH-014 Notifications Module

**Status:** Independently executable module ready for source review; production Payment publication and real recipient routing remain integration dependencies.
**Baseline:** deb77d5d104b6f6ea7b435175b8f6ad6b479b01e (origin/develop, fetched 14 December 2026 after PRs #34, #35, and #36 merged).
**Branch:** feature/notifications.
**Migration:** PR #35 V7–V10 and PR #36 are merged into develop. V11 follows the integrated production sequence and is included in this AH-014 change set; schema verification now uses the actual production V1–V11 migrations.

## Requirement traceability

| Source | Requirement | Implementation |
|---|---|---|
| FR-22 (Must) | SMS and Push on successful completion and definitive failure | SMS and Push enabled by default for typed SUCCESS/FAILURE outcomes. Payment outcome mapper emits success only for COMPLETED and failure only after the definitive release boundary (REFUNDED). |
| FR-23 (Should) | Three retries for failed SMS/email; Push scope to confirm | Configurable maximum of three additional retries is the provisional D39 proposal for all channels. Push retry scope and attempt counting remain AQ-16 / instructor-confirmation pending. |
| HC-03 | AquaCo refusal, release, SMS with a clear reason | Allowlisted provider reason codes map to plain customer-safe text; unknown codes are omitted. |
| HC-05 | SMS outage cannot change payment result; notification retries independently | Notification rows and delivery attempts commit separately after Payment commit; provider delivery is outside transactions. |
| D29 | Confirmed failure releases held funds and transitions Failed → Refunded | Mapper uses REFUNDED as the publication point for failure to ensure release has committed. The customer message does not claim a refund. |
| E01 | Support SMS, Email and Push; SMS and Push required on success/failure | All three simulation strategies exist. Email capability is disabled by default because FR-22 does not require it. |
| D39 / AQ-16 | One initial attempt plus three retries for all channels | Team-approved proposal awaiting TA confirmation; implemented only as a configurable provisional default. |
| D04 | Later event-driven evolution using an outbox and idempotent consumers | Current integration is an in-memory Spring event, explicitly temporary and not durably published. |

The original Student Brief PDF was not present in the worktree. The requirements document, decision register, module contracts, roadmap and instructor clarifications are the available sources of truth. No requirement IDs or approval statuses were inferred beyond those documents. Rejected-payment and standalone refund notifications are excluded because they are optional proposals.

## Decisions and assumptions

- COMPLETED is confirmed success. REFUNDED is the final definitive-failure point after release. FAILED is intermediate and does not publish; if release has not committed, no failure notice is created. INITIATED, FUNDS_HELD, SENT_TO_BILLER, UNKNOWN and REJECTED do not publish.
- Database logical identity is (payment_id, channel), so contradictory SUCCESS and FAILURE outcomes cannot both notify one recipient/channel for a payment. Replayed event UUIDs do not bypass this identity. The Payment-owned PaymentOutcomeEventMapper generates a deterministic event UUID from payment ID and outcome.
- SMS and Push default enabled. Email is available but defaults disabled. The first verified implementation can turn Email on with configuration.
- max-retries=3 means four attempts total. Retry delay defaults to one minute, is constant and configurable. This is provisional, not instructor-confirmed.
- Simulated adapter behavior defaults to success and can be set to RETRYABLE_FAILURE, PERMANENT_FAILURE, or UNCERTAIN for local verification. No external provider, credentials, paid service, or network dependency is added.
- V1–V10 are present on the current develop baseline. V11 is the next version and contains Notifications-owned schema. No out-of-order migration setting or migration-owner approval is assumed.

## Architecture and public contract

The package follows com.paylink.paylink.notifications with api, domain, application, infrastructure, and configuration areas.

Payment Inquiry PR #36 supplies the conditional application Clock; Notifications uses that single Clock convention and adds no competing Clock bean. Payment owns PaymentOutcomeEvent and PaymentOutcomeEventMapper in its API package. The event carries only stable event identity, payment/public reference, recipient account identity, final outcome, confirmed total, an optional safe result code, occurrence time and correlation. It reuses shared identity and Money types. Validation uses ContractValues.positiveEgp, including the database precision range. It contains no provider evidence, subscriber fields, credentials, raw response or exception text. Notifications consumes this Payment-owned API and has no dependency on Payment implementation packages.

PaymentOutcomeEventMapper maps COMPLETED to SUCCESS and REFUNDED to FAILURE; it returns empty for every other payment state. The future Payment coordinator must publish the event inside the active authoritative financial transaction and use the trusted payer account as recipient. NotificationOutcomeListener runs only after successful commit, then persists with REQUIRES_NEW. Publication outside an active transaction is unsupported and the listener does not run. Listener failures are contained and logged safely.

Accounts currently exposes AccountPort.get(AccountId) with role and wallet facts, but not phone, email, or device routing. Notifications does not read Accounts tables, invent an address, or change the Accounts API. Local simulation targets the opaque AccountId. A real provider adapter is blocked on an Accounts-owned recipient-routing contract and its privacy/consent policy.

```mermaid
sequenceDiagram
    participant P as Payment coordinator (pending)
    participant E as Spring event publisher
    participant N as Notification listener
    participant DB as Notifications database
    participant W as Scheduled dispatcher
    participant C as Channel adapter
    P->>E: Publish PaymentOutcomeEvent inside financial transaction
    P->>P: Commit authoritative outcome and required fund release
    E->>N: AFTER_COMMIT listener after successful commit
    N->>DB: Persist per-channel rows in REQUIRES_NEW
    W->>DB: Claim due row with lease
    W->>C: Deliver outside database transaction
    C-->>W: Delivery disposition
    W->>DB: Persist attempt and result in a new transaction
```

## Notification and attempt lifecycle

Each channel has an independent row and state: PENDING → PROCESSING → SENT or FAILED. FAILED means delivery exhausted/permanent failure (the business-facing term “Undelivered”). Terminal states cannot be retried automatically. Every claim creates a durable attempt record and increments the attempt count. Temporary and uncertain results retry until the configured total is reached; permanent failures stop immediately. The retry budget is read from current configuration when a row is claimed/recovered, and each in-flight claim snapshots its budget for completion. Lowering configuration terminalizes eligible rows whose consumed attempts meet the new limit. SENT means the adapter returned confirmation; the included adapters are simulators, so it is not evidence of actual customer delivery.

The dispatcher claims one due row in a short PostgreSQL transaction using a pessimistic lock with SKIP LOCKED and a bounded lease. An expired PROCESSING lease is reclaimed; its open attempt is recorded as UNCERTAIN. A new lease token fences a late worker from overwriting the reclaimed result. Delivery occurs after the claim transaction ends; result and retry schedule are recorded in a separate short transaction.

A stable notification/channel idempotency key is supplied to adapters. This supports provider deduplication where available; the simulator accepts it. The system guarantees one logical row per business outcome/channel, not exactly-once external delivery. A provider may accept a delivery and the process may crash before SENT is committed, so a retry can cause a repeated external message.

## Persistence, transactions and audit

Production migration inventory in this branch is V1–V11. V11 owns payment_notification_outcomes, notification_deliveries and notification_delivery_attempts, their checks, business-identity uniqueness, dispatch/lease indexes and attempt-history index. The notification tables reference the shared notification outcome parent, not another module’s tables. Schema tests require the exact V1–V11 inventory and validate fresh installation plus upgrades from V4, V5, and V6 with existing rows. No out-of-order setting is enabled.

Payment event publication is planned through Spring’s in-memory event mechanism from inside the active financial transaction. AFTER_COMMIT prevents listener execution on rollback, and REQUIRES_NEW ensures notification persistence cannot join or roll back Payment. Publishing outside an active transaction is unsupported. The in-memory event does not close the crash window after Payment commit but before listener persistence; a transactional outbox is a later D04 evolution, not implemented here. No external delivery runs under a Payment/wallet lock or a database transaction.

FR-25 requires audits for money movements and administrative actions; it does not require an audit record per delivery attempt. No duplicate audit subsystem was added. Safe structured logs identify notification, payment reference, channel, outcome and attempt; no phone, email, device token, message body, raw provider detail or exception message is logged.

## Configuration and local operation

Configuration properties use prefix paylink.notifications:

| Property | Default | Notes |
|---|---:|---|
| enabled-channels | SMS,PUSH | Add EMAIL to enable optional email. |
| max-retries | 3 | Additional retries; initial attempt makes four total. Range 0–20. |
| retry-delay | PT1M | Constant scheduling delay; zero is allowed. |
| processing-lease | PT2M | Must be positive. |
| poll-interval | PT2S | Must be positive. |
| simulated-disposition | DELIVERED | Local simulation result: DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE or UNCERTAIN. |
| dispatch-enabled | true | Enables scheduled polling in the application; disabled for test runs. |
| persistence-enabled | true | Turns off persistence-backed beans only in application fixtures with no notification repository scan. |

Start the existing application and PostgreSQL using the repository’s normal development setup. Flyway applies V11 with the production migration location. Run focused tests with:

~~~powershell
.mvnw.cmd '-Dtest=Notification*Test,PaymentOutcomeEventMapperTest' test
.mvnw.cmd '-Dit.test=NotificationPersistenceIT' verify
~~~

## Design patterns actually used

- **Strategy:** DeliveryPort and one deterministic adapter per channel let delivery behavior vary without changing notification creation or retry rules. The registry rejects duplicate strategies and makes missing channels explicit.
- **Observer-style event handling:** Payment owns PaymentOutcomeEvent. The future coordinator publishes inside its active financial transaction; a Spring @TransactionalEventListener(AFTER_COMMIT) observes it only after success. This is a local, synchronous in-memory observer, not durable messaging.
- Constructor injection discovers Spring strategies; it is not described as Factory Method. The module was implemented as a new feature; no before/after refactoring is claimed.

## TDD and verification evidence

Initial setup evidence: before the Notifications event and message factory existed, the focused test command failed compilation on missing API/factory symbols. That was build/setup RED evidence, not a behavioral test or a complete RED/GREEN/REFACTOR cycle. F-NOT-01 has a separate behavioral PostgreSQL RED/GREEN for final-attempt lease exhaustion; its exact output is included in the source-review report.

Focused unit coverage includes confirmed success/failure text, safe reason allowlisting, omission of unknown result codes, all payment states, state transitions, transient/permanent/uncertain outcomes, retry exhaustion bounds, terminal behavior, configuration validation, duplicate channel rejection and unsupported channel errors.

PostgreSQL Testcontainers integration coverage verifies the exact production V1–V11 order. Tests also verify persistence and attempt history; database uniqueness for event-ID-independent replay and concurrent duplicate creation; concurrent SKIP LOCKED claims; success state; retry schedule and exhaustion; permanent failure; independent channel outcomes; expired lease recovery/fencing; no event on transaction rollback; and atomic rollback when required intent persistence fails before commit. These tests use a test transaction publisher because the production Payment coordinator is not complete.

Retry budget is read from current configuration when a row is claimed or an expired lease is recovered; each in-flight claim snapshots its budget for completion. Lowering the configured limit terminalizes eligible rows that have already consumed the new limit.

Final `.mvnw.cmd clean verify` against the integrated baseline passed: 332 Surefire tests and 178 Failsafe/Testcontainers tests, with zero failures, errors or skips; Checkstyle reported zero violations and all coverage gates passed. The six Python ElectroCo mock tests passed. JaCoCo line/branch coverage is 92.1%/76.1% overall, 85.0%/77.6% across Notifications packages, and 90.0%/94.7% for the Notifications domain package. Fresh installation and upgrades from V4, V5 and V6 were verified through production V11. V7–V10 are production migrations on the current develop baseline, not test-only copies. V11 is Notifications-owned and follows those integrated migrations.

## Future integration and compatibility

1. Payment owns PaymentOutcomeEvent and its mapper. The production coordinator publishes the event inside the authoritative transaction; Notifications persists outcome and delivery intents in that same transaction before commit. Do not publish UNKNOWN, REJECTED, pre-release FAILED or intermediate states.
2. Provider delivery remains asynchronous and outside the financial transaction. A failed local intent write rolls back the Payment outcome and financial effects together, so no committed final payment can lose its mandatory notification intents.
3. Accounts owns recipient-routing contract and real provider details. Implement those adapters only after that boundary is agreed.
4. V7–V10 are integrated on develop. Re-run full V1–V11 migration verification on the publication branch and again after any later schema integration.
5. The local simulator is not real SMS, Push or Email. There is no end-to-end customer notification until Payment publication and recipient routing are integrated.

## AI prompt and implementation history

On 14 December 2026, the user requested AH-014 as a dedicated, uncommitted Notifications feature in a sibling worktree, with source review before publication. Work started from fetched origin/develop SHA 2051fa9148a0cec18a85159942f0a303c8bb61a3, used the payment outcome and shared contracts without modifying their owners, created a genuine message RED/GREEN test, added a proposed V11 migration, and implemented a local simulator. No PR, approval, commit, or push was made.
