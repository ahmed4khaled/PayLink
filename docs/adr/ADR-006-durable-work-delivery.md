# ADR 006 · Durable delivery for notifications and reconciliation

Accepted for the local Phase 2 deployment on 18 December 2026. See Student Brief §§3.4 and 4, pages 10 and 12, and ADRs 001–003 for module and data ownership.

## Decision

Keep the modular Spring process and PostgreSQL transaction boundary. Use the Compose broker overlay to run RabbitMQ and enable a transactional outbox for both workflows. The original database-only delivery route remains available for deployments that have never enabled the broker. Enable the overlay on all instances sharing a database.

```mermaid
flowchart LR
  A[Payment transaction] --> B[(Outcome + delivery intents + outbox)]
  C[Explicit report request] --> D[(Scope + outbox)]
  B --> E[Relay]
  D --> E
  E -->|persistent UUID with confirms| Q[RabbitMQ]
  Q --> N[Release notification intents]
  Q --> R[Match selected evidence]
  N --> W[Claim, deliver, record attempt]
  R --> F[(Report and findings)]
```

The outcome listener inserts delivery intents and their event before commit. A rollback removes both. The relay claims at most 128 due IDs under a 30-second database lease and publishes outside that transaction. It waits up to five seconds for confirms. An unroutable message forces reconnection. Confirmed but unconsumed events become eligible again after five minutes. Each queue has prefetch 32. A conditional update on event ID, topic and empty receipt fences duplicate effects. Acknowledgement follows the database commit. A failed consumer attempt rolls back and rejects the delivery so the outbox can retry. Monitor oldest unconsumed event, repeated attempts, unready deliveries and delivery age. A permanent processing error needs operator investigation.

The notification consumer authorizes persisted intents. Three workers claim eligible deliveries in short transactions and call the channel outside the claim. They process up to 32 each before yielding. A crash between transmission and acknowledgement can repeat an external send. Use the delivery ID at an idempotent receiver. Never promise exactly-once delivery at the transport.

The internal `ReportRequests.enqueue` command requires a provider, run key, explicit time bounds, selected payment states and immutable settlement file IDs. Its consumer invokes the reconciliation port, saves the run link, and has no path to release or capture funds. No automatic daily file selection, missing-file inference, public trigger, refund authority or change to an UNKNOWN payment follows. E13 and E14 stay open.

## Options and consequences

| Option | Advantage | Cost |
|---|---|---|
| Poll delivery tables in the monolith | Few moving parts, reliable intent persistence | Original single poll every two seconds lags by thousands under the measured mix. No broker evolution for report requests. |
| Publish directly after commit | Little code and low steady-state overhead | A crash in between can lose an event. Publishing before commit can expose a rollback. |
| Outbox and two queues | Recovery across broker outages, independent consumers, same financial commit | Additional writes, retained events, retries, a broker volume and monitoring. |
| Split services and databases now | Separate scaling and release cycles | More deployment, credentials, schema evolution and consistency work than the measured bottleneck warrants. |

The brief independently requires evolution. The shared ledger lock had already been narrowed before enabling RabbitMQ. Any improvement in the lock experiment belongs to the lock change.

## Verification and rollback

`RabbitWorkIT` stops the real broker application, verifies rollback, restarts delivery, repeats both receipts and checks one unmatched settlement report and zero financial writes. The load test follows ordinary completed payments through the same consumer. For an outage keep the outbox, restore RabbitMQ and let pending work drain. Before reverting to database-only polling, quiesce producers, check no unconsumed events or unready intents remain, then switch all instances together. Keep V19 and both durable volumes. Restore a compatible application revision after testing against that schema. Never delete a shared volume to roll back.
