# AI-assisted design pattern critique evidence

This audit artifact captures genuine code-specific AI critique prepared against the final repository on 18 December 2026. It does not claim that these prompts or answers were part of the original implementation conversation, were written by a student, or received teammate approval. Historical implementation prompts and commit results remain in `docs/prompt-log.md` and Git.

## Adapter — provider boundary

**Problem and final mapping:** ElectroCo, AquaCo, and TopUpNet have different protocols and uncertainty rules. `integration/api/BillerAdapter.java`, `BillerAdapterRouter.java`, and provider packages isolate them from Payment.

**Before evidence:** Phase 1 `docs/design/modules.md` and `docs/design/architecture.md` specify an Integration responsibility but contain no executable provider adapter implementation. This is the actual design baseline; no historical Java snippet is available.

**Prompt:** “Review the current `BillerAdapter` and router for a safe provider extension. Identify coupling that would let provider wire data or uncertainty leak into Payment. Propose only changes supported by current code and contracts.”

**AI answer and critique:** The current boundary already normalizes provider outcomes and routes by biller code. Keep selection in the router. Unknown or mismatched evidence must not become success or failure. A biller-specific branch inside Payment would violate the boundary. No additional code is warranted. The response was accepted because the tests and current ports already enforce the separation.

**Final code:** `BillerAdapterRouter` selects an implementation; `AquaCoAdapter`, `ElectroCoV1Adapter`, `ElectroCoV2Adapter`, and `TopUpNetAdapter` validate their own evidence. V2 is mock-profile-only. No unverified external contract is inferred.

## Strategy — fee rules

**Problem and final mapping:** Service pricing can be fixed, percentage/minimum, tiered, or promotional. The implementation is in `fees/domain` and uses exact-decimal `Money` values.

**Before evidence:** The pre-implementation project design specifies fee examples and pricing responsibility but no runtime fee rules. There is no earlier Java fee implementation in the feature history.

**Prompt:** “Review fee calculation for a safe strategy boundary. Check exact decimal arithmetic, promotion selection, and whether provider/payment orchestration should branch on fee type. Suggest the smallest justified change.”

**AI answer and critique:** Fee rule implementations already calculate through a common rule contract and preserve decimal values. Replacing `BigDecimal` with floating point or moving fee-type conditions into Payment would reduce correctness and increase coupling. A second strategy layer would duplicate the existing one. The no-change recommendation was accepted.

**Final code:** Fee rule types encapsulate calculations. Quote persistence records the accepted principal, fee, total, pricing date, and evidence. Fee, promotion, and persistence tests verify the implementation.

## State — payment lifecycle

**Problem and final mapping:** A timeout is ambiguous, while confirmed and definitively refused outcomes have distinct wallet effects. `payments/domain/PaymentStateMachine` checks permitted transitions; `PaymentOutcomeProcessor` applies evidence and ledger effects.

**Before evidence:** Phase 1 `docs/design/payment-state.puml` is the actual pre-implementation lifecycle specification. Commit `69e7577` introduced the executable state machine and exhaustive tests. There was no earlier Java state-machine implementation in that history.

**Prompt:** “Review the transition graph and outcome processing. Find any route where an allowed state edge could authorize a capture or release without definitive evidence, or where UNKNOWN releases funds.”

**AI answer and critique:** The state machine validates edges only, so it is not evidence authority. The application processor must remain the path that pairs definitive outcomes with capture or release. UNKNOWN and exhausted inquiries retain the original hold. Moving wallet effects into the enum or treating a permitted edge as provider proof would be unsafe. The separation was accepted.

**Final code:** `PaymentStateMachine` restricts edges. `PaymentOutcomeProcessor` requires typed outcome evidence and performs idempotent wallet operations in a database transaction. `PaymentAdmissionIT`, `PaymentLifecycleIT`, and `PaymentRestJourneyIT` cover transitions and balances.

## Observer — payment outcome notifications

**Problem and final mapping:** A completed/refunded payment needs durable notification intents without a post-commit loss window. `NotificationOutcomeListener` observes `PaymentOutcomeEvent` and persists intents before the payment transaction commits.

**Before evidence:** Commit `2e021c3` added the first implementation. Its parent contains Payment lifecycle code but no Notification module or listener. There was no earlier observer implementation.

**Prompt:** “Review `NotificationOutcomeListener` and the transactional outbox flow. Check rollback behavior, whether the listener can deliver in a financial transaction, and duplicate redelivery.”

**AI answer and critique:** Recording the intent before commit preserves atomicity. Sending SMS/Push in the listener would hold the financial transaction over the network and could deliver for a rolled-back payment. Delivery belongs in separate workers, with event identity fencing duplicates and acknowledgement after commit. Broker messages should carry identifiers rather than financial authority. The advice was accepted.

**Final code:** The listener records notification intent and durable work; the relay publishes event IDs; channel workers deliver and persist attempts. `NotificationPersistenceIT` and `RabbitWorkIT` cover rollback, outage, and duplicate delivery.

## Factory — customer-safe messages

**Problem and final mapping:** Provider reasons can contain private or unsafe text. `NotificationMessageFactory` selects approved wording from an allowlist and formats immutable outcome facts.

**Before evidence:** Commit `2e021c3` introduced the first notification renderer with the module. Its parent has no notification message renderer, so no earlier production snippet is claimed.

**Prompt:** “Review message construction for provider-text exposure and financial claims. Confirm the failure path gives a clear reason only when an allowlisted PayLink-owned mapping exists.”

**AI answer and critique:** The allowlist prevents arbitrary provider text from being echoed. A generic message alone is unclear for AquaCo's confirmed over-bill refusal. The audit found that `amount-exceeds-bill` was filtered before event creation. The narrow fix adds stable `BILL_AMOUNT_EXCEEDED`, maps it to plain-language SMS text, and leaves raw evidence in history/audit. A generic raw-code fallback would be unsafe. This finding was fixed in source and added to regression coverage.

**Final code:** `PaymentOutcomeProcessor` maps only the known AquaCo reason to `BILL_AMOUNT_EXCEEDED`; Payment owner views allowlist the stable code; `NotificationMessageFactory` produces its explanation. `PaymentRestJourneyIT` checks FAILED then REFUNDED, one RELEASE, and the SMS text.

## SOLID and module evidence

| Principle | Concrete evidence | Boundary check |
|---|---|---|
| SRP | State validation, outcome application, ledger, and notification delivery have separate owners. | Payment transitions do not render or send notifications. |
| OCP | `BillerAdapterRouter` accepts another adapter and configuration. | The extra-biller fixture registers an adapter without changing unrelated Payment behavior. |
| LSP | Providers implement the same `BillerAdapter` contract. | Provider tests assert equivalent semantics; an adapter cannot invent a terminal result when evidence is uncertain. |
| ISP | Wallet, Fraud, Catalog, Fee, Audit, and Reconciliation use narrow module ports. | Callers depend on only the operations they require. |
| DIP | Application services call module API ports; infrastructure supplies JDBC, HTTP, broker, and simulation adapters. | Architecture tests reject forbidden package dependencies. |
