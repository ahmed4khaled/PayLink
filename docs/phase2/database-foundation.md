# Phase 2 database foundation

6 December 2026 · AH-005A schema candidate with AH-005C integrity guards. Ahmed authorized the initial V1–V6 implementation and proposed the Wallet finalization mechanism for teammate review. Sama and Basmala still need to review their tables. The [physical Mermaid ERD](#physical-erd) shows the implemented schema. The [Phase 2 logical ERD](database-erd.puml) includes later design candidates and extends the [historic Phase 1 ERD](../design/database-erd.puml).

## Executable foundation

Flyway manages production SQL under `src/main/resources/db/migration`. The PostgreSQL integration suite uses the same classpath location. The existing V1 probes still use `db/foundation-test` and `db/jpa-foundation-test` in the test source set. Spring Data JPA/Hibernate implements the Payment mappings under D06/E20. Runtime settings are `ddl-auto=validate`, `open-in-view=false`, and `spring.sql.init.mode=never`.

## Physical schema and constraints

Use UUID PKs where cross-module identity is needed, `timestamptz` for instants, `date` for Cairo business date, EGP with `NUMERIC(18,2)` and exact decimal checks. Validate external precision before PostgreSQL can coerce it. Round calculated fee/commission at the named application boundary with HALF_UP, and retain exact principal, fee and total. Store immutable references and checked enum/status values, with FK indexes where accessed. Use restrictive deletes for financial references.

| Owner | Table family and keys | Critical constraints and indexes |
|---|---|---|
| Accounts · Sama; Authentication sessions are future work | `accounts`, `account_credentials`, `account_blocks`; planned `login_sessions`. | Accounts owns normalized phone lookup, account role and verification codes, one password-hash row per account, canonical phone normalization, and credential hashing. Authentication will own session token generation, digest, expiry/revocation and session policy when implemented. |
| Wallet/Ledger · Sama | `wallets`, `ledger_accounts`, `top_ups`, `financial_movements`, `ledger_entries`, `commission_awards`. | One EGP wallet per account with immutable identity. Unique wallet buckets and system codes. The movement operation key identifies a posting. Signed ledger lines are the balance source. `finalized` seals each movement. The funding kind selects merchant reference or source-wallet transfer key. Funding material is immutable and only status updates are allowed on a top-up. V6 adds the payment-wallet and same-payment hold FKs, one hold/commission movement per payment, mutually exclusive capture/release, and a unique positive award per payment. V8 adds immutable biller/principal/fee hold material, legacy hold backfill, and `FEE_INCOME`. V9 seeds `CARD_CLEARING` for confirmed card credits. |
| Audit · Ahmed | `audit_log_entries`. | Immutable fact ID. Exactly one actor form: account FK or system component. Safe action, reason, source and object references, occurrence timestamp, correlation ID, optional movement FK. Indexed by actor, movement, object, correlation and time. |
| Catalog · Basmala | `billers`, `biller_services`, `service_input_fields`. | Stable biller code and provider service code unique per biller. Checked service amount bounds and subscriber-field length. The schema stores subscriber definitions and routing IDs. Adapters own protocol, credentials and endpoints. |
| Fees · Basmala | `fee_rules`, `fee_tiers`, `promotions`. | One active base rule per service with shape checks for fixed, percentage-plus-minimum, and tiered rules. Rates are fractions, e.g. `0.015`. Unique tier upper bounds and at most one open tier. Promotion dates represent Cairo business dates. V4 permits overlapping rows. E11 specifies how Fees reads them at quotation time. |
| Payment · Ahmed | `payment_quotes`, `payments`, `payment_status_history`, `status_inquiry_attempts`. | Append-only quote holds price, EGP, business date, accepted routing, subscriber values, expiry, and pricing/inquiry evidence refs. Payment references quote, payer and payer wallet through composite FKs and maintains its immutable admission identity. Ordinary deletion and truncation of payments are blocked. Unique payer/key, public reference and per-biller provider correlation. Optional versioned fingerprint pair. Eight states, ordered history, and inquiry due/lease fields. |
| Fraud · Ahmed | `payment_attempts`. | One attempt per payment with the same payer. AH-010A/B uses the payer/time index for the exact lower-exclusive, upper-inclusive D26/E10 query. Eligibility and active-block exclusion remain admission responsibilities. D23/E09 exposure comes from payment and financial state. |

Payment amounts are read from the immutable accepted quote. The schema permits reuse of a quote across distinct keys pending policy. Fingerprint encoding, backfill and mutation rules remain unresolved and must be settled before fingerprint-based replay is enabled. Holds are located by payment ID in Wallet's movements, with a typed self-reference on capture/release. This avoids a reverse Payment-to-Ledger FK. Award eligibility, state edges, and evidence authority remain business rules. The schema checks paid receipts against `COMPLETED`, allows `FAILED` and `REFUNDED` separately, and supplies no automatic refund action.

The Student Brief requires exact ledger-derived balances, holds, replay and fee/audit behavior (pp. 2–9), and at least ten relational tables with repository migrations (§3.4, p. 10). The 22 tables satisfy the structural minimum. §2.6 pricing is configuration: EGP 2.50 for electricity/water, 1.5% with EGP 1 minimum for mobile, EGP 2 up to EGP 200 and EGP 4 above for internet, a zero-fee promotion for the selected biller, and 40% agent commission. This foundation supplies representations and test data. The catalog/fees owner will add approved production configuration. No fee, retry, limit, or promotion policy is encoded as a migration default.

### Payment persistence · AH-007A/B/C

The new files live in `src/main/java/com/paylink/paylink/payments/domain` so they can use the module's package-private `PaymentStatus` and state machine. All eight production types in this slice have package visibility. The public `payments.api` contract stays at the DTO boundary.

| Files | Table and responsibilities |
| --- | --- |
| `PaymentQuoteEntity.java`, `PaymentQuoteRepository.java` | `payment_quotes`. Immutable accepted quote loaded by quote ID and payer. Maps routing and owner UUIDs, `timestamptz` as `Instant`, the Cairo business date as `LocalDate`, evidence references, exact `BigDecimal` amounts as `numeric(18,2)`, and ISO `EGP` as `char(3)`. `@JdbcTypeCode(SqlTypes.JSON)` maps the subscriber field string map to JSONB. The existing `Money` and `ContractValues` validate amounts before PostgreSQL can round them. |
| `PaymentEntity.java`, `PaymentRepository.java` | `payments`. Lookup by UUID, public reference, or payer/key. The assigned identity, payer, wallet, accepted quote, biller, key and creation instant have no mutators and are mapped as non-updatable. Hibernate dirty checking saves changes to the status, dispatch correlation and claim time, result and receipt, and the nullable opaque `smallint`/`bytea` fingerprint pair. Payment amounts come from the accepted quote. |
| `PaymentStatusHistoryEntity.java`, `PaymentStatusHistoryRepository.java` | `payment_status_history`. An immutable entry with an `@EmbeddedId` for `(payment_id, sequence_no)`. The history query returns rows for one payment in ascending sequence. Status fields on payment and history use the existing `PaymentStatus` enum and store string names. |
| `PaymentInserts.java`, `PaymentInsertsImpl.java` | One shared Spring Data fragment invokes `EntityManager.persist` for all three entity types. It requires the caller's transaction. Assigned non-null IDs never drive `save` or merge-based new-entity detection. Repositories expose focused reads and insert, with no delete operations. |

Account, Wallet and Catalog references remain scalar UUIDs. Existing PostgreSQL foreign keys protect quote ownership, payer wallet ownership and biller routing. The quote and history entities have Hibernate `@Immutable` mappings backed by the existing database triggers. Repository queries are Spring Data derived methods and JPQL. Native PostgreSQL SQL is used only by tests for cross-module fixtures, database constraints and lock instrumentation.

`PaymentPersistenceIT.java` validates the production migrations with Hibernate and verifies the mapped behavior against PostgreSQL. The fixture-only restart probe in `PostgresMigrationIT.java` skips Hibernate schema validation because it creates only its probe table. Its default-location case keeps validation enabled and points Hibernate at the test schema Flyway migrates. The migration assertions are unchanged.

For a future outcome, the caller opens the transaction and uses `PaymentRepository.findForUpdate` to acquire `PESSIMISTIC_WRITE` on a fresh, existing Payment row. Call the internal status method on the managed entity so each edge passes through `PaymentStateMachine`. The caller must establish business evidence, follow the lock order below, append history, and commit the related financial and audit writes together. Provider I/O belongs outside the transaction. The lock test proves contention for an existing row. The unique payer/key test proves the PostgreSQL constraint. Concurrent admission, replay recovery, fingerprint policy, Wallet/Fraud/Audit integration and provider outcome orchestration remain separate work.

In Laravel terms, the three entities correspond to Eloquent models with casts, such as a JSON array cast. The history model uses JPA's embedded ID for the two-column key. The repositories and insert fragment correspond to focused queries and insert methods called within `DB::transaction`. `findForUpdate` corresponds to `lockForUpdate()`, and Hibernate flushes managed changes at the caller's transaction boundary.

### Fraud attempt persistence · AH-010A/B

`PaymentAttemptEntity` maps V5 `payment_attempts` with scalar UUIDs for attempt, Payment, and payer and maps `attempted_at timestamptz` as an `Instant`. It is an immutable Hibernate mapping with no cross-module association. Its constructor truncates instants to microseconds, matching PostgreSQL storage precision. F-25-01 removes duration selection from the repository. Callers supply both boundaries at storage precision. See the [Fraud contract](module-contracts.md#fraud-coordination--ah-009-and-ah-010) for AH-010E's normalization and fractional-boundary rules.

`PaymentAttemptRepository` is a restricted Spring Data repository: lookup by attempt UUID, explicit assigned-ID insert through the `PaymentAttemptInserts` fragment, and a JPQL `long` count for `payer_account_id = ?`, `attempted_at > windowStart`, and `attempted_at <= currentAttemptTime`. It exposes no save, update, or delete. Insert requires an existing caller transaction. Query auto-flush makes the current insertion visible to its count in that transaction. V5's unique payment reference and composite Payment-owner FK remain the duplicate and ownership authority; V1–V6 are unchanged.

`FraudPersistenceIT` uses PostgreSQL 17 Testcontainers and valid Account, Wallet, Catalog, quote, and Payment SQL fixtures. It verifies explicit windows of 30, 60, 90, and 30.25 seconds over the same stored data, and tests a lower boundary between representable microseconds. It also verifies current-attempt inclusion, query visibility before caller rollback, transaction propagation, database SQLSTATEs, Flyway history, and Hibernate `ddl-auto=validate`. D26 qualification, replay and payment flush order, the Accounts-owned admission lock and block lifecycle, business-rejection persistence, configured-window composition, and daily exposure aggregation remain integration work.

Hibernate `@Immutable` applies to ORM-managed writes. The V5 table has no database-level append-only enforcement, so direct SQL can still update or delete attempt rows subject to the database's permissions and constraints.

## Ledger invariants and write protocol

Payment stores the payer account, its wallet and the accepted quote as separate references. Ensure the wallet and quote both belong to the payer through owner validation and consistent relational constraints. The quote retains biller input separately. Use the payer account for fraud attempts and exposure lookups.

Ledger account types are wallet AVAILABLE and HELD, system CARD_CLEARING, biller payable per provider, and PayLink fee income. D19 holds the full total from the authenticated payer’s available funds. Capture removes that specific hold, credits principal to payable and credits the fee to income. Release restores the same payer’s funds on definitive failure. Eligible completed agent payments debit fee income and credit the payer’s wallet with the rounded 40% commission in the same transaction, with one award per payment. A confirmed card top-up debits CARD_CLEARING and credits available. Uncertain card funding creates no credit.

D19 example in EGP: an agent starts with 1,000.00 available. The hold is 352.50 for a 350.00 bill and 2.50 fee. Upon capture, the 1.00 commission leaves PayLink with 1.50 net fee income and the agent with 648.50 available. A confirmed payment failure releases the 352.50 hold back to the agent with no commission.

D47 example in EGP: a 500.00 transfer from an agent with 2,000.00 available to a customer with 100.00 available leaves 1,500.00 and 600.00 respectively. The combined 2,100.00 is conserved. The transfer posts −500.00 to agent AVAILABLE and +500.00 to customer AVAILABLE in one balanced movement. No clearing account, fee or commission applies. The logical top-up record distinguishes card and cash, retaining the destination wallet in both cases. Cash records also retain source agent wallet, transfer key and amount for replay comparison. Card records retain the existing unique merchant reference. Enforce the required fields by funding type, distinct cash wallets and no duplicate cash movement.

V2 enforces EGP and nonzero finite signed lines. Every new movement starts with `finalized = false`. The only movement update is a one-way seal that preserves its material fields. A ledger-line insert takes `FOR NO KEY UPDATE` on the visible parent movement, which conflicts with the finalization update. The lock is held until the transaction ends. The guard rejects missing/invisible parents and late lines. One deferred check per inserted movement re-reads the actual movement and its complete lines at commit, then requires `finalized = true`, at least two entries, and an exact signed sum of zero.

Statement triggers reject ordinary deletion and truncation on funding history, movements, ledger lines, ledger account identities, quotes, payments, audit, status history, and commission awards. Ledger lines and the other append-only facts still reject updates. Wallet identity is immutable. Payment and top-up status can change subject to the existing shape checks and their material identity guards. Schema owners can alter or disable triggers. Runtime role permissions require coordination.

### Wallet posting protocol

Ahmed's proposed implementation for teammate review follows this transaction sequence:

1. Begin the caller transaction.
2. Acquire the required domain locks and validate the Wallet and Payment business rules.
3. Insert the unfinalized movement with its stable operation key.
4. Insert all ledger entries.
5. Finalize the movement with `UPDATE ... SET finalized = true`.
6. Append the required audit facts.
7. Commit the transaction. A failed deferred check rolls back the movement, lines and other writes in that transaction.

Database balance and finalization do not establish correct movement-specific posting amounts, sufficient available balance, valid provider confirmation, correct commission eligibility, or complete atomic payment orchestration. Services must include the appropriate audit, state-transition and other writes in the transaction and keep provider I/O outside financial database locks. PostgreSQL may round excess input precision to the declared scale. Amount validation before persistence remains required.

### Orchestration integration guidance

1. For admission, lock the payer’s account row and resolve its payment key before creating an admission, counting exposure or recording velocity. The database unique pair is the backstop. On a unique race, roll back the losing transaction and read the committed original in a fresh transaction before comparing the fingerprint. For existing-payment transitions, acquire the Payment row first, then the payer account row when applicable. Lock affected wallet rows in ascending stable ID order before reading balances. Cash top-up uses the same wallet order, resolves its stable transfer key before further validation or posting, and checks available balance after locking. Card posting locks its destination wallet. Use JPA `PESSIMISTIC_WRITE` and verify the generated PostgreSQL locking behavior.
2. Under the proposed READ COMMITTED protocol, run balance and exposure checks in fresh statements **after** the relevant locks. Keep the persistence context scoped to the unit of work. Avoid previously cached state, dirty entities and any implicit autoflush before locks. Flush explicitly at a deliberate point after posting so constraints and unique conflicts surface before publishing. Convert database exceptions at the outer boundary, with whole-transaction rollback.
3. Capture or release, corresponding history, commissioning, audit and event insert commit together. For refusal record Failed and Refunded history with the mandatory release. Retries, callbacks and reconciliation converge on the same guarded outcome. Verify single disposal, duplicate race, balanced postings and rollback in business tests. The foundation row-lock test proves only the underlying mechanism.
4. Commit the dispatch claim before HTTP. Do not hold locks while waiting for external results, notifications or broker. Re-query by stable reference on uncertainty. Only definitive evidence can resolve Unknown. Preserve funds after retry exhaustion.

## Migration coordination

Ahmed coordinates versions and dependencies. Sama owns Accounts/Auth/Wallet schemas and migration verification. Basmala owns Catalog/Fees/Integration/Reconciliation schemas. Ahmed owns Payment/Fraud/Notifications/Audit and limit configuration schemas. Add cross-module references after their owners' base tables exist. Review upgrade and clean DB validation for every migration. The fixture `V1` namespaces are test-only and do not reserve a production Flyway version.

Confirm later version allocations with the table owners before feature branches add numbered SQL. Test both an empty database and an upgrade from the last merged schema. D21 fingerprint comparison and D47 atomic source/destination posting and audit are still service integration work.

### PL-MIG-01 · AH-005A implementation for review

The six-file AH-003D allocation replaces the older nine-file proposal. Payment references stay scalar in base movements until V6. Production migrations on this branch:

| Version and filename | Owner | Tables, constraints and prerequisites |
|---|---|---|
| `V1__accounts_and_auth.sql` | Sama | Accounts, credentials, sessions and blocks. |
| `V2__wallet_ledger_and_funding.sql` | Sama | EGP wallets, ledger accounts, funding, movements and ledger lines. Depends on V1. |
| `V3__audit_log.sql` | Ahmed | Append-only facts. References V1 actors and V2 movements. |
| `V4__catalog_and_pricing.sql` | Basmala | Billers, services, input fields, fee rules, tiers and promotions. |
| `V5__payment_admission_and_fraud.sql` | Ahmed | Quotes, payments, history, inquiries and attempts. References V1, V2 and V4. |
| `V6__payment_financial_constraints.sql` | Sama and Ahmed | Payment-linked movement constraints and commission awards. References V2 and V5. |
| `V7__account_block_management.sql` | Sama | Account block lifecycle and audit links. |
| `V8__wallet_posting_metadata.sql` | Sama | Immutable hold material and shared Wallet posting metadata. |
| `V9__card_clearing_account.sql` | Sama | Seed the `CARD_CLEARING` counterparty used by confirmed card funding. |
| `V10__authentication_session_idle_timeout.sql` | Sama | Persisted authentication session idle timeout. |
| `V11__notifications_module.sql` | Ahmed | Durable notification delivery and attempt history. |
| `V12__account_verification_evidence.sql` | Sama · active PR #43 | Verification evidence and status history. This branch does not contain or alter the migration. |
| `V13__authentication_failed_login_lockout.sql` | Sama · active PR #43 | Persisted failed-login lockout state. This branch does not contain or alter the migration. |
| `V14__card_funding_recovery.sql` | Sama | Per-wallet card idempotency key, synthetic-reference fingerprint, and provider transaction reference with uniqueness and immutable-material guard. Allocated after active PR #43 V12/V13; merge this migration after #43. Does not alter previously applied migrations. |

Later migrations may include production pricing seed data after owner sign-off, runtime roles, payment persistence adjustments and any fingerprint backfill, limits configuration, callback receipts, outbox, and settlement/reconciliation. Allocate those incrementally on the merged baseline.

### Local verification and owner review

1. Start Docker. For a disposable PostgreSQL database run `.mvnw.cmd '-Dit.test=DatabaseSchemaIT' verify` on Windows (or `./mvnw -Dit.test=DatabaseSchemaIT verify`). For the stack use `docker compose up --build -d`. Spring starts Flyway against the configured PostgreSQL datasource and applies production V1–V6. Inspect `flyway_schema_history` for successful versions and checksums. Keep the production and test fixture locations separate.
2. Run `.mvnw.cmd clean verify` before review. Review fresh migrations, repeat startup and upgrade checks as well as negative SQL cases. The PostgreSQL checks prove database acceptance/rejection. They do not prove concurrent admission or atomic orchestration.
3. Sama reviews V1/V2 and V6: normalized phone and session data, cash/card source links, immutable wallet and funding material, role and balance validation, movement membership, and Ahmed's proposed finalization protocol.
4. Basmala reviews V4 and the V5 quote interface: routing IDs and safe evidence, fee strategy values and tier boundaries, business dates, and when the approved pricing configuration can be seeded.
5. Ahmed reviews V3/V5/V6: actor/audit ownership, payer-scoped uniqueness and future fingerprints, attempt ordering, lease and dispatch evidence, and the payer wallet/hold/award constraints. Coordinate transaction and locking proofs before real posting.

Change an unapplied migration during review only when it has not been applied to a shared or persistent database. Recreate disposable test databases when checking such edits. Once a migration is shared/applied, preserve the checksum and add a forward migration for changes. Coordinate version numbers with all owners. Keep Flyway out-of-order disabled.

## Physical ERD

Lines represent SQL foreign keys. Composite keys enforce the payer, wallet, biller, and referenced movement kind even when a relationship is drawn once. A draft movement can temporarily have zero entries. A committed movement has at least two and is finalized. Mermaid's many-side notation leaves the precise minimum to this constraint.

```mermaid
erDiagram
    financial_movements {
        uuid movement_id PK
        string operation_key UK
        boolean finalized "false on insert, true before commit"
    }
    accounts ||--o| account_credentials : credential
    accounts ||--o{ login_sessions : authenticates
    accounts ||--o{ account_blocks : blocks
    accounts ||--o| wallets : owns
    accounts ||--o{ payment_quotes : requests
    accounts |o--o{ audit_log_entries : actor
    wallets |o--o{ ledger_accounts : wallet_bucket
    wallets ||--o{ top_ups : destination
    wallets |o--o{ top_ups : cash_source
    wallets ||--o{ financial_movements : posting_wallet
    wallets ||--o{ payments : payer_wallet
    top_ups |o--o| financial_movements : funding_source
    payments |o--o{ financial_movements : payment_source
    financial_movements |o--o| financial_movements : hold_reference
    financial_movements ||--o{ ledger_entries : lines
    ledger_accounts ||--o{ ledger_entries : posted_to
    financial_movements |o--o{ audit_log_entries : movement
    billers ||--o{ biller_services : offers
    billers ||--o{ promotions : discounts
    biller_services ||--o{ service_input_fields : requires
    biller_services ||--o{ fee_rules : prices
    fee_rules ||--o{ fee_tiers : thresholds
    biller_services ||--o{ payment_quotes : routed_service
    payment_quotes ||--o{ payments : accepted_quote
    payments ||--o{ payment_status_history : transitions
    payments ||--o{ status_inquiry_attempts : inquiries
    payments ||--o| payment_attempts : fraud_attempt
    payments ||--o| commission_awards : award
    financial_movements ||--o| commission_awards : commission_posting
```

### PL-TX-01 · Review boundary

AH-003C DTOs carry trusted actor and correlation data for future transactional audit. The database lock and rollback rules above describe implementation obligations. A durable claim is separate from actual send evidence, and neither establishes a definitive outcome. Ambiguous recovery remains open, with no basis for blind redispatch or fund release. The exact isolation protocol, wallet-ID comparator, physical uniqueness constraints and award record policy still require owner review.

> **PR #23 ownership reconciliation:** Accounts owns credential persistence and hashing under [ADR-001](../adr/ADR-001-architecture-style.md); Authentication session persistence remains future work. No credential module transfer is implied.
