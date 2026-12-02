# ADR-003 · Data ownership and ledger

**Status:** Proposed for team approval. Exact-decimal money, ledger-derived balances, and the bill-plus-fee hold are Phase 1 requirements. The physical schema, lock order, and posting constraints below require review.

## Context and problem

The logical ERD attaches every posting to a wallet. The payment sequence also needs to account for biller principal and PayLink fee income. A payment can race another payment, a callback, or a retry, so ownership and locking need to be explicit.

## Alternatives

| Alternative | Advantages | Disadvantages |
|---|---|---|
| Wallet-only entries and application-side counterparty tracking | Closest to the original ERD with fewer entities. | Biller payable and fee income are outside the balanced movement history. |
| Mutable wallet balances plus an independent audit log | Fast balance reads. | Creates another source of truth and risks divergence from the ledger. |
| Signed postings to wallet and system ledger accounts | Represents principal, fees, and commissions together. Can derive wallet balances and check each movement independently. | Requires ledger-account ownership rules, movement checks, and a lock around each wallet write. |

## Proposed decision and consequences

Keep one PostgreSQL database with ownership by module. Wallet is the only posting writer. A stable wallet row serializes writes under `READ COMMITTED`. Read the balance in a separate statement after acquiring the lock. Payment owns state transitions and composes wallet and audit writes inside its transaction. Network calls happen outside that transaction. Unique operation keys and guarded state changes handle retries. Foreign keys can cross ownership boundaries where useful. Repository APIs remain private.

Use Flyway and the isolated test migration to verify infrastructure now. Allocate business migrations after the schema is approved. Validate movement balancing, negative balance prevention, and concurrent idempotency against PostgreSQL before exposing payments.

- [Physical schema proposal](../phase2/database-foundation.md)
- [Team decision register](../phase2/team-decisions.md)
