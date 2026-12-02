# ADR-002 · Module communication

**Status:** Proposed for team approval. Interface-based module communication and post-commit notification independence come from Phase 1. The outbox design and broker choice are pending.

## Context and problem

Payment needs synchronous results for fraud and wallet admission. Notification delivery and settlement processing have independent retry schedules. A failure between database commit and event delivery can lose work unless the event is durable.

## Alternatives

| Alternative | Advantages | Disadvantages |
|---|---|---|
| Direct module calls for every operation | Simple call graph and immediate responses. | Outside providers can delay payment and a failure can couple unrelated flows. |
| Direct calls for atomic commands, durable local dispatch for deferred work | Shares one JDBC transaction where needed. Durable deferred work can survive restart. | Requires job claims, retry tracking, and idempotent consumers. |
| Broker transport from the first slice | Demonstrates independent consumers early. | Adds broker configuration and delivery failure modes while the core is still being built. An outbox is still needed to bridge the database and broker. |

## Proposed decision and consequences

Use typed in-process ports for synchronous commands. A composition-level handler can call Integration and Payment for callbacks without a package dependency cycle. Record a durable event with the outcome and deliver it after commit. Start with a local dispatcher, then evolve Notifications and Reconciliation to a broker-backed path in a separate Phase 2 change. Preserve the working local version in Git. RabbitMQ remains a candidate for that later change.

Consumers must tolerate redelivery. A notification consumer writes its own delivery job before acknowledging. A reconciliation consumer sends evidence through Payment's outcome port. Neither consumer owns payment state or wallet postings.
