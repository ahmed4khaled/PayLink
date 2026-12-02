# Module boundaries and draft contracts

Only the exact-decimal `shared.Money` record is implemented. The package map, signatures, errors, and transaction conventions below are review proposals. Package directories are created when their first working use case needs them.

## Package conventions and ownership

Use `com.paylink.paylink.<module>`. Export use cases and contract values from `api`. Put orchestration in `application`, policy and model in `domain`, JDBC and external clients in `infrastructure`, and REST mapping in `web`. Keep `shared` small and independent of Spring.

| Module | Responsibility and data ownership | Allowed module dependencies |
|---|---|---|
| `shared` | `Money` and future cross-module values with demonstrated use | None |
| `accounts` | Account lifecycle, verification, account blocks | Audit |
| `auth` | Credentials, session hashes, and role lookup | Accounts, Audit. Registration can be coordinated at the application composition boundary. |
| `wallet` | Wallets, funding records, ledger accounts and postings | Audit. Receives account IDs through application commands. |
| `catalog` | Billers, services, and required input metadata | Audit |
| `payments` | Quotes, payment state/history, dispatch, and status inquiries | Accounts, Wallet, Catalog, Fees, Fraud, Integration's outbound API, Audit |
| `integration` | Provider protocol adapters and verified callback receipts | Audit. Ingress uses a composition handler to call both Integration and Payment. |
| `fees` | Configured pricing, promotions and commission records | Catalog, Audit. Payment coordinates Wallet posting. |
| `fraud` | Admission rules and attempt history | Receives snapshots from Payment and returns a decision. Accounts writes blocks. |
| `notifications` | Provider-independent delivery, jobs, and retries | Payment event contract. No write dependency on Payment or Wallet. |
| `reconciliation` | Settlement imports, comparisons, reports, and differences | Catalog, Payment query and outcome APIs, Audit |
| `audit` | Append-only audit facts and audit queries | None |
| `support` | Cross-module search, block management, and discrepancy review | Accounts, Payment, Reconciliation, Audit |

All modules may use `shared`. Import only another module's `api` and consume immutable values. Direct writes to another module's tables, repository calls across modules, and cycles are prohibited by the proposed boundary. An application service coordinating local consistency owns the JDBC transaction. Called writers join it. External delivery runs outside it.

## Shared values and errors

- `Money(BigDecimal amount, Currency currency)` uses Java's ISO currency representation and exact addition/subtraction. Arithmetic across currencies fails. Construction and arithmetic preserve decimal scale, and record equality follows `BigDecimal.equals`. Use numeric comparison explicitly when scale is immaterial. Supported currencies, external precision, and rounding belong to approved business policies.
- Consider typed UUID wrappers such as `AccountId`, `WalletId`, and `PaymentId` once multiple ports share the values and mixing them is a realistic error.
- Consider `ActorContext(actorId, actorKind, authorities, correlationId)` at the trusted authentication or worker boundary. Identity format, roles, and provisioning stay subject to approval. Never infer the actor or authority from a request body.
- Proposed HTTP errors use Spring `ProblemDetail` with a stable application code and correlation ID. Distinguish malformed input (400), missing authentication (401), missing authority (403), missing resource (404), conflicts (409), and business validation (422). Keep provider payloads and secrets out of responses. Map errors at the web boundary. A recorded payment rejection remains a payment result. No global error handler is part of the foundation.

## Draft public interfaces

Signatures use proposed type names. `Result` values express expected business outcomes. Transport, validation, and repository exceptions are translated at the corresponding module boundary.

| Contract and owner | Methods and contract values | Error and idempotency behavior | Transactions and dependencies |
|---|---|---|---|
| `AccountPort` · Accounts | `get(AccountId) → AccountSummary`, `lockForAdmission(AccountId) → AccountSnapshot`, `setBlock(BlockCommand, ActorContext) → BlockView` | Typed missing-account or state conflict. Duplicate block command replays by operation ID if exposed to retries. | Admission lock requires caller transaction. Block changes and audit commit together. Uses Audit. |
| `WalletPort` · Wallet | `balance(WalletId) → WalletBalance`, `hold(HoldCommand) → HoldResult`, `capture(CaptureCommand) → MovementRef`, `release(ReleaseCommand) → MovementRef` | Holds can return insufficient funds. Incompatible operation replay or missing hold returns conflict. Stable movement keys and single disposal of a hold. | Posting joins caller transaction with wallet lock and audit. Uses Audit. |
| `CatalogPort` · Catalog | `listActive() → List<BillerSummary>`, `getService(ServiceId) → ServiceDefinition`, `save(ServiceChange, ActorContext) → ServiceDefinition` | Unknown or disabled service is explicit. Unique service code and version check guard repeated administrative writes. | Read queries and audited local writes. Uses Audit. |
| `FeePort` · Fees | `quote(ServiceId, Money, LocalDate) → FeeQuote`, `planCommission(FeeQuote, AgentId) → CommissionPlan`, `recordCommission(CommissionPlan, MovementRef) → CommissionView` | Missing rule is a configuration error. Reuse a persisted quote for payment replay. One commission record per eligible payment. | Pricing reads, commission write joins completion. Uses Catalog and Audit. |
| `FraudPort` · Fraud | `recordAttempt(AttemptContext) → AttemptSnapshot`, `evaluate(FraudContext) → FraudDecision` | A distinct admission is keyed by payment attempt ID. A rejection or proposed block is returned with a stable reason. | Recording joins admission under the account lock. Evaluation uses supplied account, limit, and exposure snapshots. |
| `BillerAdapter` · Integration | `code() → BillerCode`, `inquire(BillInquiry) → InquiryResult`, `submit(BillerRequest) → BillerResult`, `inquireStatus(PaymentReference) → BillerResult` | Distinguishes definitive refusal, success, accepted/pending, and uncertainty. Use stable merchant reference for provider deduplication and status lookup. | Network calls run outside financial transactions. Outbound API has no Payment dependency. |
| `PaymentUseCases` · Payments | `inquire(InquiryCommand, ActorContext) → QuoteView`, `pay(PayCommand, ActorContext) → PaymentView`, `get(PaymentReference, ActorContext) → PaymentView`, `applyOutcome(OutcomeEvidence) → OutcomeResult` | Return original payment on same customer/key and intent. Reject changed intent. Outcome reports applied, duplicate, conflict, or ineligible. | Owns admission, dispatch claim, and completion transactions. Composes the module APIs listed above. |
| `AuditPort` · Audit | `append(AuditFact) → AuditId` | Audit fact includes an actor, reason, time, and object reference. Financial writes fail if required audit cannot persist. Use a stable fact ID for the same financial operation. | Joins originating write transaction. No dependencies on business modules. |

Names may change after reviewing assisted payment funding, quote lifetime, fraud semantics, and actor provisioning. Do not publish these signatures as a stable API until their inputs and policies are approved.
