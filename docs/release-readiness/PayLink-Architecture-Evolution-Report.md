# PayLink Architecture Evolution Report

## Final architecture

PayLink remains a Java/Spring modular monolith with PostgreSQL and module-owned application, domain, API, and persistence packages. Payment admission and its wallet hold are atomic. Provider calls run outside that financial transaction. Only authoritative confirmed evidence captures the hold; definitive refusal releases it; ambiguity remains `UNKNOWN` with the hold intact.

Notifications and Reconciliation evolved to durable asynchronous consumers through the V19 transactional outbox and an optional RabbitMQ Compose overlay. Payment outcome intents and work events commit together. The relay publishes event IDs with broker confirms, and consumers acknowledge after their database work commits. Duplicate deliveries are fenced by persisted event identity. RabbitMQ outage delays work while outbox records remain available for retry.

Reconciliation accepts an explicit provider, run key, time window, payment-state set, and settlement file IDs. It stores a report and differences. It has no capture, release, refund, or payment outcome command. Automatic daily file selection and any inference from a missing row remain disabled while E13/E14 are unresolved.

The final source diagram is [evolved-architecture.puml](../phase2/evolved-architecture.puml). The initial design source pack remains under [`docs/design`](../design/architecture.md): use case, class, bill-payment sequence, failed-payment release sequence, payment state, and ER diagrams. The Phase 2 logical database view is [database-erd.puml](../phase2/database-erd.puml). ADR-001 through ADR-003 cover architecture, communication, and ownership; ADR-006 records the broker/outbox choice and alternatives.

## ADR and trade-off evidence

| Decision | Selected approach | Compared alternative and reason |
|---|---|---|
| ADR-001 | Layered modular monolith | Microservices added network, deployment, and consistency costs to a three-person local project. |
| ADR-002 | Typed module ports and synchronous application calls, with durable async work where required | Shared tables or direct cross-module internals weaken ownership. Direct post-commit publish can lose events across a crash. |
| ADR-003 | Module ownership in one relational database; immutable balanced ledger postings | Independent service databases complicate atomic wallet/payment effects. Mutable balance columns weaken replay and auditability. |
| ADR-006 | Transactional outbox plus RabbitMQ for Notifications and explicit Reconciliation requests | Database polling remains simpler, but does not demonstrate the required evolution and lags under the measured mix. Direct publish after commit risks lost events. Immediate service split exceeds the measured need. |

The original database-only route remains available for environments that have never enabled the broker. Rollback preserves V19 and durable volumes; it does not downgrade schema or delete data.

## Architecture evidence and limits

- `RabbitWorkIT` runs against PostgreSQL and RabbitMQ and covers broker outage, redelivery, consumer rollback, and report-only reconciliation.
- `PaymentOutcomeProcessor`, `WalletPort`, and the outcome transaction preserve capture/release idempotency and financial invariants.
- `ReconciliationMatcherTests`, `ReconciliationPersistenceIT`, and `RabbitWorkIT` verify discrepancy reporting with zero Payment or Wallet writes.
- E13/E14 still block authoritative settlement completeness, revisions, and a production daily schedule. No financial policy was added to close that gap.
- ElectroCo V2 remains mock-only and selected only under its mock profile. ElectroCo V1 remains the default. External signing, replay, freshness, and credentials need provider approval.
- Performance is reported as **NFR-02 not repeatably compliant**. Three clean minute windows produced 6,019, 6,029, and 5,999 committed completions. The measured pool has headroom, and evidence does not establish a further low-risk bottleneck to optimize.
