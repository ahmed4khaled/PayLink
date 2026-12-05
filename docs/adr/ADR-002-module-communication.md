# ADR-002 · Module communication and event evolution

**Status:** Accepted with implementation constraints (D03–D04). Same-deployable consumer topology awaits TA confirmation.

**Revision:** 3 December 2026. **Evidence:** Requester-reported team agreement (E21). No instructor response supplied.

## Context and options

| Option | Trade-off |
|---|---|
| Direct interfaces only | Simple local transactions and immediate results. Provider outage or process death can affect or lose deferred work without durable delivery. |
| Interfaces and local dispatch, then RabbitMQ/outbox | Preserves local financial consistency, creates an observable evolution baseline, and makes remote delivery replayable. Requires outbox claims, confirms, retries and idempotent effects. |
| Broker everywhere or independent services from day one | Independent infrastructure and scale, but harder transaction semantics and no demonstrated first monolith baseline. |

## Decision and consequences

Use synchronous Java ports for local coordination and HTTP for public/provider access. Record a working local asynchronous baseline before the evolution milestone. Add RabbitMQ with transactional outbox and idempotent consumers for Notifications and Reconciliation in milestone F. The current proposal runs consumers in the same deployable app. Keep broker calls outside financial transactions. Ack after consumer commit, expect redelivery, and give each consumer its own stable receipt/business key. Payments owns outcomes even when a reconciliation handler supplies evidence. Callback composition prevents a Payment/Integration dependency cycle. No broker was added by this ADR.

Sources: brief §§3.4, 4, Phase 2 item 4 (pp. 10, 12), [team decisions](../phase2/team-decisions.md). Pending: independent deployment grading, event envelope details, lost callbacks and authoritative settlement evidence.
