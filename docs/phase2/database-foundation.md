# Database foundation and physical schema proposal

Flyway is wired to the application's Spring JDBC datasource. The fixture lives under `src/test/resources/db/foundation-test` and is selected only by the migration integration test. Application startup looks for future approved SQL under `src/main/resources/db/migration`. There are no production business migrations at this stage.

## Proposed physical slice

This revises the [logical ERD](../design/database-erd.puml) where it ties all entries to a wallet. Table names, relationship details, and precision require team approval before numbered production migrations are created.

| Table and owner | Proposed columns and keys | Integrity and access |
|---|---|---|
| `accounts` · Accounts | UUID PK, role, verification level, created instant | Check approved roles and states. Identity, login keys, and provisioning are handled after AQ-01/AQ-04. |
| `wallets` · Wallet | UUID PK, account FK, ISO currency, created instant | Candidate unique account/currency pair. Stable lock row. No authoritative balance columns. |
| `ledger_accounts` · Wallet | UUID PK, currency, kind, optional wallet FK or system code | Unique wallet/bucket and system-code/currency pair. A check distinguishes wallet buckets from system counterparties. |
| `financial_movements` · Wallet | UUID PK, unique operation key, kind, source reference, creation instant | Add payment/top-up FKs after those modules have tables. For each payment allow at most one capture-or-release movement. |
| `ledger_entries` · Wallet | Movement FK, line number, ledger-account FK, signed amount, currency | PK candidate `(movement_id, line_no)`. Index ledger-account FK for aggregation and use a currency-matching FK or equivalent check. Reject zero postings. |
| `audit_log_entries` · Audit | UUID PK, trusted actor, action, reason, event time, correlation ID, entity reference, optional movement FK | Index entity/reference and timestamp. Commit required audit with the operation. Define system actor representation before choosing its FK. |

Candidate amount storage is PostgreSQL `NUMERIC(18,2)` and Java `BigDecimal`. Verify supported currencies, input precision, and rounding before binding SQL and DTOs. Use `timestamptz` for instants. Wallet available and held are separate ledger accounts. System accounts represent funding clearing, biller payable, and fee income. Each movement is a set of same-currency signed deltas summing to zero. Enforce that constraint across the set at commit if approved, and cover invalid and empty movements with database tests. Restrict ledger and financial audit tables to appending through their owners. Corrections add compensating movements.

## Proposed transaction protocol

1. For payment writes, lock Payment, then the customer admission row, followed by affected Wallet rows in stable ID order. A Wallet-only operation locks the wallet. Use `SELECT … FOR NO KEY UPDATE` on stable account and wallet rows.
2. At `READ COMMITTED`, read sums and policy state in statements after acquiring the necessary locks. Every posting path follows the wallet lock protocol. Hold only when available covers the full quoted total. Verify later capture/release references that payment's specific hold.
3. Append movements, entries, and audit and write corresponding payment state/history in one local transaction. Unique operation keys cover competing retries. Callback competing with another outcome uses the same guarded transition and posting path. Publish after commit.
4. Commit the dispatch claim before external HTTP calls. Treat missing definitive evidence as uncertain, keep the hold, and query status or reconcile. Provider calls never hold database locks.

## Migration ownership and allocation

Assign one version coordinator for `src/main/resources/db/migration`. After schema approval, reserve V1–V9 for Accounts, Wallet and Audit foundations, V10–V19 for Catalog and Fees after their dependencies land, V20–V29 for Payments and Fraud, and V30 onward for integration, async work, and reconciliation. These are proposed merge windows. The coordinator allocates the next actual version in merge order and renumbers pending files before merge if needed. An already applied version is immutable. Add a forward migration to correct it. Test clean DB setup and upgrades with PostgreSQL. The fixture V1 has its own location and its version is available for production SQL.

- [ADR-003](../adr/ADR-003-data-ownership-and-ledger.md)
- [Team decision register](team-decisions.md)
