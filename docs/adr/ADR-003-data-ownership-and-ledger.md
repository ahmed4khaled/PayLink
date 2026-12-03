# ADR-003 · Data ownership and financial integrity

**Status:** Accepted with implementation constraints (D05, D07–D13, E15/E20). Physical constraints remain design until feature migrations and tests exist.

**Revision:** 3 December 2026. **Evidence:** Requester-reported team agreement (E21).

## Context and options

| Option | Trade-off |
|---|---|
| Wallet-only postings plus separate counterparty totals | Fewer tables. Fails to represent principal, fees and clearing in one balanced movement. |
| Mutable balances plus separate transaction log | Fast reads. Multiple truths can drift under partial writes and do not meet the brief’s ledger-derived balance rule. |
| Append-only signed postings to wallet and system accounts | One reconstructible balance and checked conservation of value. More rows and constraints, with contention managed by explicit locks and indexed queries. |

## Decision and consequences

Keep module-owned tables on a single PostgreSQL database. Wallet owns posting and balances. Use exact decimals, wallet and counterparty accounts, stable movement keys, unique disposal and commission guards, row locking and atomic rollback. Account and wallet rows are stable lock targets. Application services coordinate transition, postings, audit and event records in one transaction. Audit owns its table, with an owner API joining the financial write. JPA represents the mapping and lock mode. PostgreSQL constraints and business tests must prove correctness. Ahmed allocates migration order, feature owners write migrations and Sama verifies in CI.

Sources: brief §§2.2–2.3, 2.5–2.7, FR-4/5/10/12/17/25 (pp. 2–6, 8–9), [database foundation](../phase2/database-foundation.md). D19 assigns holds, disposal and eligible commission to the agent payer’s own wallet. D47 records the agent cash transfer as a balanced movement between two wallets, with Wallet as sole writer and the required audit in the same transaction. Daily-exposure interpretation, applicable instructor confirmations and acceptance evidence for production append-only rules remain pending.
