# PayLink Design Patterns and Refactoring Report

## Pattern evidence

The patterns below solve distinct problems and map to actual source packages. The five worked AI critiques in [`ai-code-review-evidence.md`](../phase2/ai-code-review-evidence.md) were newly captured during this final audit. They are labeled as current review evidence, not reconstructed historical conversations or teammate approvals. Historical prompts, red/green/cleanup commits, and corrections remain in [`docs/prompt-log.md`](../prompt-log.md) and Git.

| Pattern | Problem and source | SOLID relationship | Evidence |
|---|---|---|---|
| Adapter | Provider wire formats are isolated under `integration`; `BillerAdapter` normalizes outcomes and `BillerAdapterRouter` binds by biller code. | OCP: a new adapter/configuration can be added without provider logic in Payment. DIP: Payment calls the port. | `MockProviderAdapterTests`, provider HTTP tests, `ProviderMocksIT`, and the V2 changed-file inventory. |
| Strategy | `fees/domain` models fixed, percentage/minimum, tiered, and promotional calculations behind fee rules using `Money`/`BigDecimal`. | OCP: fee behavior is selected by rule type; exact-decimal value objects keep financial math explicit. | Fee strategy and pricing tests, plus versioned configuration persistence tests. |
| State machine | `payments/domain/PaymentStateMachine` owns the legal payment transition graph; outcome processing separately requires evidence and wallet effects. | SRP: graph validation is separate from orchestration. LSP is not claimed for enums; substitutability is not relevant here. | Exhaustive 64-pair transition test and PostgreSQL lifecycle/recovery suites. |
| Observer | `notifications/application/NotificationOutcomeListener` observes a payment outcome event before commit and persists intents with the payment outcome. | DIP: the payment outcome contract is consumed through the event type. SRP: listener records intents; dispatcher performs delivery. | `NotificationPersistenceIT` rollback/commit tests and `RabbitWorkIT` outbox recovery. |
| Factory | `notifications/domain/NotificationMessageFactory` renders customer-safe text from immutable outcome facts and an allowlist of explanations. | SRP: channel adapters deliver text, while the factory creates it. ISP: callers provide a narrow immutable event. | Message-factory tests and HC-03/HC-05 persistence journeys. |

## Refactoring evidence and provenance

The repository has actual test-first and cleanup history for Payment idempotency, wallet concurrency, and the TopUpNet failure fixture. See `docs/phase2/implementation-evidence.md` for the exact RED, GREEN, and cleanup commits. Several patterns were introduced with their owning module in one implementation commit. No pre-pattern executable code or original refactoring exchange exists for those cases. This report does not invent one. The separate current audit critiques show the actual final code, concrete alternatives considered, and the risks rejected. **This means the brief's per-pattern historical “code before” artifact and student-authored critique are not fully evidenced for direct introductions.** The team should supply genuine original artifacts if they exist outside this repository or confirm the acceptable alternative with the instructor; this report does not claim full rubric completion.

ElectroCo V2 is a historical concrete refactoring case: the unique PR #55 commits added the V2 integration, and `b792c11` consolidated duplicate money/signing code. The signed wire change stays inside Integration, mocks, tests, and configuration. See `electroco-v2-boundary.md` for the complete inventory.

## AI use and human judgment

[`docs/prompt-log.md`](../prompt-log.md) includes the original structured implementation prompts, answers/results, and rejected or fixed proposals. The Phase 2 log records at least six new entries and at least five corrected/rejected suggestions, including incorrect client-side throughput classification, a benchmark drain issue, lock contention, notification-delivery setup, and migration count assumptions. The log preserves actual evidence and does not convert current audit text into student-authored history. Each teammate must be able to explain their own commits in the individual discussion.
