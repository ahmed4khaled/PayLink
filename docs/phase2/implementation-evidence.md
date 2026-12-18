# Phase 2 implementation evidence

## Commit history and test-first work

| Behavior | Failing specification | Implementation | Cleanup |
|---|---|---|---|
| Replayed payment, HC-01 | a144697 | 54094c8 | 7bae6f1 isolates replay resolution |
| Independent wallet captures | 213fbf4 | 0b25d03 | cea148c isolates the competing transaction fixture |
| Mock failure for a normal TopUpNet request | 86a5a18 | ae63ca8 | 11b630c confines configuration to startup and validates the choice |

The third test first observed success when the demo needed a delayed failure. It exercises the mock contract. The wallet test first waited on the system ledger lock. The update reads immutable bucket identity, retaining first-use serialization and financial locks. Use `git show` on these revisions to inspect the changes. No student-authored review or retroactive red commit is implied.

## Five design decisions in code

Source paths below are relative to `src/main/java/com/paylink/paylink`. The review questions and answers summarize this integration analysis. Where a class was introduced directly, no prior implementation or original student refactoring conversation is available. The risk descriptions below are comparisons, not historical code samples. Keep the original team evidence alongside these notes.

| Pattern and folder | Problem and prior evidence | Review question and answer | Critique and final code |
|---|---|---|---|
| Adapter · integration/electroco | Two competing V2 representations after combining #55 with the V2 prototype. See 06f83a2. | How should Payment consume renamed fields and piasters? Select one adapter by configuration and normalize provider evidence. | Two codecs could disagree about signatures. b792c11 removes ElectroCoV2Wire, retains ElectroCoV2Money and delegates signing to ElectroCoRequestSigner. |
| Strategy · fees/domain | Pricing differs by service. The original rule types were introduced directly. | How can one call compute fixed, minimum-percentage or tiered fees? Dispatch through FeeRule.calculate(principal). | A floating point shortcut could lose fractional piasters. Fixed, Percentage and Tiered use Money and BigDecimal. Payment preserves the agreed quote. |
| State machine · payments/domain | A provider timeout leaves the outcome uncertain. See 69e7577. | Can timeout authorize FAILED? Keep UNKNOWN until definitive evidence. | An allowed edge alone cannot move funds. PaymentStateMachine.transition checks edges, the application layer verifies evidence and posts the wallet outcome. This is a table-driven state machine. |
| Observer · notifications/application | Post-commit intent creation risked a gap between payment and notification. Compare 778bdc3 with its parent. | When must a listener record intent? Subscribe to PaymentOutcomeEvent before commit. | Sending on that listener would extend the financial transaction. NotificationOutcomeListener records the intents, then an outbox event releases them to workers. |
| Factory · notifications/domain | Channels need one safe rendering of an immutable outcome. See 2e021c3. | How should a simulated SMS or push message receive a reference and amount? Construct the text once via NotificationMessageFactory.create. | Do not echo arbitrary provider text. The factory uses a finite safe-reason mapping and formats the confirmed total. It is a simple factory. |

## Hard cases

| Case | Executable evidence | What to inspect |
|---|---|---|
| 01 | PaymentAdmissionIT | Concurrent matching requests commit one payment, fraud attempt and hold. |
| 02 | ElectroCoV1AdapterTests, PaymentAdmissionIT | Timeout maps to uncertain. UNKNOWN retains the hold through exhausted inquiries. |
| 03 | ProviderMocksIT, PaymentAdmissionIT, NotificationPersistenceIT | Authentic AquaCo over-bill refusal and status, definitive failure releases the full hold, auditable outcome and message. These are complementary cases. |
| 04 | PaymentAdmissionIT, WalletCashTopUpIT | Competing keys cannot overspend the same wallet. |
| 05 | NotificationPersistenceIT | Exclusive claims, retry limits and undelivered state. Failed transport runs independently of settlement. |
| 06 | CallbackReceiptPersistenceIT, ProviderMocksIT, PaymentAdmissionIT | Equivalent callback converges, conflicting receipt cannot change funds, competing success captures once. |
| 07 | ReconciliationMatcherTests, ReconciliationPersistenceIT, RabbitWorkIT | Conflict when evidence lists a failed payment, immutable results and report-only broker processing. |
| 08 | PaymentInquiryPersistenceIT, BillerAdapterRouterTests, ProviderMocksIT | Register an extra MockBiller and catalog fixture for real PostgreSQL inquiry. The router binds by biller code. The three deployed adapters additionally exercise real wire protocols. |

The [change boundary](electroco-v2-boundary.md) covers a version replacement. The extra registered biller test covers the separate extensibility case.
