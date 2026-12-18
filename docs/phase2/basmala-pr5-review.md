# Basmala Phase 2 review and discussion notes

This status is based on the repository requirements/decision docs and the PR5 base available during implementation. `docs/requirements.pdf` is the original brief; the repository also warns that the PDF was not re-inspected in the previous documentation review, so the matrix below should be checked against the course copy before final submission.

## Requirements traceability snapshot

| Requirement area | Repository evidence on PR5 base | Status / remaining action |
|---|---|---|
| Catalog/service discovery and subscriber validation (FR-6–8, PL-CAT) | `catalog` package, `CatalogPort`, `CatalogService`, `SubscriberInputValidator`; Catalog contract tests | Present on stacked base; verify PR #50 merge and admin persistence scope before calling complete |
| Fee/commission calculation (FR-16, D10/D13) | `fees` package, `FeePort`, `FeePricingService`, `FeeRule`; fee unit/persistence tests | Present on stacked base; promotions and every approved pricing case need integrated verification; wallet commission posting remains Wallet-owned |
| ElectroCo V1 baseline (FR-13/15, D37) | `ElectroCoV1Adapter`, `electroco-v1-contract.md`, mock and Java/Python tests | V1 regression suite passed locally (11 tests); provider external wire compatibility is not claimed |
| ElectroCo V2 and provider extensibility (D37) | PR5 `ElectroCoV2Adapter`, exact money converter, signer, selection config, mock and tests | Implemented with user-approved provisional mock contract; not external-provider approved; V2 requires `electroco-mock` profile and secret |
| AquaCo XML provider | Not on this PR5 base; PR4 branch not incorporated | Blocked on PR4 integration; review secure XML handling and adapter tests on that branch |
| TopUpNet async provider/callback | Receipt contract is present; TopUpNet adapter/mock not on PR5 base | Blocked on PR4; callback receipt is not authentication and does not apply Payment state |
| Callback deduplication (D34) | `BillerCallbackPort`, receipt service/controller, persistence migration V12 and tests | Receipt-only behavior present on PR #48 base; origin authentication and Payment application remain unavailable |
| Payment dispatch/outcome and recovery (PL-PAY, D28) | Provider-neutral adapter interface; Payment-owned contracts/implementation are on other feature refs | Depends on PR #49/payment lifecycle integration; V2 does not alter Payment state or recovery |
| Settlement/reconciliation (FR-26, D35–36) | Settlement implementation exists on `feature/settlement-reconciliation`, not this base | PR3 dependency; do not treat absent settlement evidence as failure. E13/E14 and D35 operational details remain gated |
| Docker three-provider environment (D32) | Existing Compose supports ElectroCo mock; AquaCo/TopUpNet absent on base | ElectroCo config extended; combined Compose runtime is blocked on PR4 |

## Discussion guide

- **Catalog** owns billers, services, input requirements, activation and subscriber validation. Payment calls its API contract; provider-specific formats stay in Integration.
- **Fees** calculates the accepted service fee and commission plan from configured rules. Wallet owns posting the commission; calculation is not a ledger movement.
- **Provider integration** uses the Adapter pattern: each adapter maps the common `BillerAdapter` API to a wire protocol. `ElectroCoAdapterSelection` selects one ElectroCo implementation for the existing `ElectroCo` routing key, so Payment does not know provider versions. V1 is the default; V2 requires the explicit mock profile and secret.
- **ElectroCo V2** demonstrates extension with changed field names, integer piasters, exact decimal conversion, and body HMAC signing while keeping `BillerAdapter` and `Money` unchanged. The signed mock contract is provisional and body-only; it does not protect method/path or freshness and is not production authentication.
- **AquaCo** is intended to exercise SOAP-style XML over HTTP and bill-specific error mapping. Its adapter is not on the current PR5 base, so demonstrate it only after PR4 is integrated.
- **TopUpNet** accepts asynchronous payment requests and resolves them later. Acceptance is pending, not success. A callback receipt is normalized and deduplicated; that proves receipt processing only. It does not authenticate the sender or authorize a Payment transition.
- **Idempotency** ties retries to stable operation identity and request contents, allowing identical repeats while rejecting changed intent. Provider correlation reuse with changed mock payment data returns conflict.
- **Reconciliation** compares internal records with settlement evidence and surfaces mismatches for review. It must not automatically turn missing evidence into payment failure or mutate wallet balances.
- **Docker mocks** make provider routes, failure scenarios, signing and status lookup reproducible. The current Compose mock retains V1 and V2 paths in one ElectroCo service; AquaCo/TopUpNet are a separate dependency.

## Demonstration sequence and boundaries

1. Run `python -m unittest -v test_server.py` in `mocks/electroco-v1` to show preserved V1 behavior, signature rejection, V2 inquiry/payment/status, and conflicting correlation handling.
2. Run `./mvnw -Dtest=ElectroCoV2MoneyTests,ElectroCoRequestSignerTests,ElectroCoAdapterSelectionTests,ElectroCoV2AdapterTests,ElectroCoV1AdapterTests test` (Windows: `mvnw.cmd`) to show exact conversion, HMAC, selection, V2 wire mapping, and V1 regression.
3. Start the mock with a test-only environment secret and show health on `/health`; V2 POSTs require `X-ElectroCo-Signature`. Never use the test secret outside the mock.
4. Demonstrate callback receipt deduplication separately from authentication and Payment state application.
5. Demonstrate AquaCo, TopUpNet, Payment recovery, and settlement only after their owning branches are integrated and verified.
