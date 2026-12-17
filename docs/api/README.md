# PayLink REST API contracts

Status: **partial implementation.** This branch implements 11 Sama-owned Authentication, Accounts, Wallet, and Agent operations. The three Payment operations remain planned. The current implementation baseline is `origin/develop` at `20557d0b3c137a5f9d06571b009a1e479e23ce7d`; hosted PR #43 (account verification/authentication policies) and PR #46 (card funding) are still dependencies. The API contract is [openapi.yaml](openapi.yaml).

This document records both the implemented Sama-owned HTTP surface and the separately approved Payment contract. No Payment, card-funding, account-verification mutation, payment-search, or end-to-end bill-payment controller is claimed here.

## Implemented Sama-owned HTTP operations

| Method and path | Roles | Success | Behavior |
|---|---|---:|---|
| `POST /api/v1/auth/login` | Public | 200 | Verify credentials through existing Authentication/Accounts services; return one opaque bearer token only on success. |
| `POST /api/v1/auth/logout` | Customer, Agent, Support, Admin | 204 | Revoke only the session presented on this request. |
| `POST /api/v1/accounts` | Public | 201 | Register a Customer with BASIC verification and its personal wallet; reject extra/privileged fields. |
| `GET /api/v1/accounts/me` | Customer, Agent, Support, Admin | 200 | Read the current persisted actor's safe profile. |
| `GET /api/v1/accounts/{accountId}` | Support, Admin | 200 | Look up a safe account profile; no wallet, credential, or session data. |
| `GET /api/v1/accounts/{accountId}/blocks` | Support | 200 | Read newest-first block history. |
| `POST /api/v1/accounts/{accountId}/blocks` | Support | 201 | Create a reasoned manual block; Accounts writes the audit fact transactionally. |
| `POST /api/v1/accounts/{accountId}/blocks/{blockId}/lift` | Support | 200 | Lift one selected, started manual block with a reason. |
| `GET /api/v1/wallet/balance` | Customer, Agent | 200 | Read the authenticated actor's ledger-derived available and held EGP balances. |
| `GET /api/v1/wallet/movements` | Customer, Agent | 200 | Read owner-scoped ledger history using a stable keyset cursor. |
| `POST /api/v1/agents/cash-top-ups` | Agent | 201 / 200 replay | Atomically move Agent-owned available funds to a Customer wallet with an idempotency key. |

Resource identity comes from the validated opaque session. Client account IDs are used only where an operation explicitly targets a resource (Support/Admin lookup and block management, or an Agent's Customer recipient); they never select the caller's wallet or role. Health and API documentation are public. Other paths are denied by default.

PR #43 is not merged, so this branch exposes verification level in safe profile reads but does not add a verification mutation or enable D15. PR #46 is not merged, so card top-up is not exposed; no provider stub or unconfirmed top-up limit is introduced. Admin agent provisioning and Ahmed-owned payment search remain outside the available application contracts. E02/E05 remain unspecified and E06 lockout remains disabled; E03/E04 session defaults are still pending instructor confirmation.

## Payment contract scope

## Scope and authority

Payment operations in the contract cover:

- `POST /api/v1/payments/inquiries`
- `POST /api/v1/payments`
- `GET /api/v1/payments/{reference}`

Proposed authenticated Catalog discovery routes (not currently available at runtime) are:

- `GET /api/v1/catalog/billers`
- `GET /api/v1/catalog/billers/{billerId}/services`
- `GET /api/v1/catalog/services/{serviceId}`

`CatalogAdminPort` and `FeeConfigurationPort` are trusted module commands, not HTTP endpoints. The feature worktree has no bearer-session filter or Spring Security principal adapter. The AH-013A adapter currently exists only in a separate uncommitted worktree; integrate and review it before adding administrator routes. Admin requests must derive `ActorContext` from the validated server principal and must not accept actor identity or role in request bodies. The OpenAPI contract therefore documents no Catalog/Fees write paths yet.

The proposed Catalog read policy requires a valid bearer session and allows all authenticated roles. Basmala approved this implementation direction; team approval of the external contract remains pending. To avoid publishing an unapproved security contract, these paths are not yet included in `openapi.yaml`. The controller is conditionally registered only when the official AH-013A `RestSecurityConfiguration` is on the classpath; the feature worktree currently has no such boundary, so these routes are not published at runtime. Changing OpenAPI alone would not enforce authentication.

It maps the current `PaymentUseCases` types to HTTP and follows D10, D12, D16, D18–D21, D24, D27–D31 and D40. The Student Brief and accepted team decisions remain authoritative. See the [decision register](../phase2/team-decisions.md#payment-and-rest-approvals-on-13-december-2026) and the remaining instructor and owner decisions below.

The APIs do not accept a client-supplied payer account, wallet, amount, fee, total, state, provider correlation, evidence, or commission. Trusted authentication, the accepted quote, module-owned persistence, and provider adapters supply those values.

## Endpoint inventory and semantics

| Operation | New success | Existing/replay success | Domain outcome | Contract errors |
|---|---|---|---|---|
| Bill inquiry | `201 Created` with `OfferedQuote` | Payment replay does not apply to inquiry | `422` with `InquiryProblem(REFUSED)` or `503` with `InquiryProblem(UNAVAILABLE)` | RFC 9457 problems for validation/auth/not-found/server failures |
| Execute payment | `201 Created` only after a new logical payment is persisted, with current `PaymentView` and `Location` | `200 OK` for an identical payer/key/request replay | A persisted business rejection is represented by `PaymentView.state=REJECTED`; uncertainty by `UNKNOWN` | Admission failures return Problem Details and never claim `201` or a `PaymentView` |
| Get payment | `200 OK` with current `PaymentView` | Same | Any of the eight persisted states may be returned | Validation/auth/not-found/server problems |

The public `PaymentUseCases.pay` signature returns `PayResult(PaymentView, PayDisposition)` with `CREATED` or `REPLAYED`. AH-008 implements that disposition in the persistent admission seam. No complete `PaymentUseCases` Spring bean exists yet: AH-011 must compose fraud, exposure, wallet, status-history and audit effects before the caller-owned transaction commits. Payment state, timestamps and a controller-side existence check cannot establish disposition under concurrency.

### Business outcomes are not all HTTP failures

`PaymentView` is the existing customer-facing result. A newly created logical payment may legitimately return:

- `COMPLETED` after synchronous confirmation and capture;
- `REJECTED` for a safe, persisted business rejection such as an approved Fraud reason or insufficient funds;
- `UNKNOWN` after a pending or ambiguous provider result, with funds preserved;
- another current state when processing has not reached a final state.

HTTP `409` is reserved for request-contract conflict such as changed intent under the same payer-scoped idempotency key. HTTP `410` means the accepted quote is expired and must be replaced. Authentication, authorization, malformed requests, and missing resources remain transport/contract errors expressed as Problem Details.

Authentication failure, invalid requests, active blocks, missing or out-of-scope quotes, expired quotes and idempotency conflicts create no payment. A valid newly admitted request rejected by single-payment limits, daily exposure, velocity or insufficient funds persists as `REJECTED` and returns 201. Commit the required attempt, status history, audit and any applicable block effect with the rejection. Business rejection must not roll back those writes.

## Authentication and authorization

D16 uses database-backed opaque sessions over `Authorization: Bearer <opaque-session-token>`. The existing Authentication module generates cryptographically secure random tokens, stores only token digests, and enforces expiration and revocation. The security and REST adapters listed above validate those sessions and derive the trusted actor.

The server enforces these rules.

- Payment controllers must consume the trusted `ActorContext.Authenticated` provided by the implemented bearer integration; clients never send account ID or role.
- Inquiry, execution and owned lookup permit authenticated `CUSTOMER` and `AGENT` payers under D18/D19. Each uses only that payer's personal wallet and owned resources.
- The earlier `PaymentApplication` remains an unregistered in-memory test harness, not a production `PaymentUseCases` implementation. The persistent AH-008 admission service authorizes trusted `CUSTOMER` and `AGENT` actor roles against the locked Accounts snapshot.
- `GET /payments/{reference}` permits only the authenticated payer who owns the payment.
- This contract does not silently grant Support or Admin read access. FR-20 support search needs a separate endpoint and authorization decision.
- Missing/invalid/expired/revoked session: `401`.
- Valid session with a disallowed role (`ADMIN` or `SUPPORT`): `403`.
- A nonexistent quote/payment and one outside the authenticated payer's owned scope both return `404`; the response must not reveal another payer's resource.
- Customer self-registration and Login are implemented in this branch and listed above. Payment still depends on the missing orchestration/controller and on a funding flow that provides the required balance.

Protected-route `401` responses include `WWW-Authenticate: Bearer realm="PayLink"`; the generic invalid-login `401` does not advertise an authenticated session challenge. Token issuance, validation, revocation, and single-session logout are implemented. E03/E04 defaults await instructor confirmation, E06 lockout is disabled, and E02/E05 remain unspecified.

## Common HTTP conventions

### Versioning and media types

- Public API prefix: `/api/v1` under D40.
- Successful and domain-outcome bodies: `application/json`.
- Transport, validation, authentication, authorization, conflict, expiry and unexpected failures: `application/problem+json` with the RFC 9457 extension described below.
- Request JSON rejects unknown top-level properties in the planned schemas.

### Identifiers and tokens

- UUID-backed IDs use canonical JSON strings and cannot be the nil UUID.
- `PaymentReference` and reason/result tokens follow `ContractValues.token`: first character alphanumeric; remaining characters alphanumeric or `. _ : -`; maximum 64 characters for references/reasons.
- `idempotencyKey` uses the same token grammar with maximum 128 characters.
- The execute request keeps `idempotencyKey` in the JSON body because that is the existing `PayCommand` signature. This contract does not invent an `Idempotency-Key` header.

### Money

Money is an object, never a JSON floating-point number:

```json
{
  "amount": "352.50",
  "currency": "EGP"
}
```

The amount is an exact non-negative decimal within `NUMERIC(18,2)` and has at most two fractional digits. Responses should serialize two digits for a stable human-readable EGP representation. Principal must be positive; fee may be zero; total must equal principal plus fee. Those cross-field invariants remain server-side validations aligned with `ContractValues.total`.

### Time

- Public instants use RFC 3339/ISO-8601 `date-time` strings normalized to UTC (`Z`).
- Business dates and fraud attribution use Africa/Cairo under D24, but are not exposed in these three DTOs.
- Quotes expire five minutes after creation under D30. A quote is expired when current time reaches `expiresAt`.
- D31 sets a configurable subscriber inquiry deadline per provider, with a five-second default. Timeout returns 503 without creating an accepted quote, payment or hold. E19 instructor confirmation remains pending. D31 adds no retry policy.
- ElectroCo inquiry uses `ELECTROCO_V1_INQUIRY_TIMEOUT`, default `PT5S`, independently of the ten-second `ELECTROCO_V1_PAYMENT_TIMEOUT` used for submission and status recovery.

### Schema and server-side enforcement

OpenAPI rejects unknown client-supplied request fields, including payer, wallet, principal, fee, total, state, evidence, provider correlation and commission material. JSON Schema also enforces identifier/token shapes, decimal-string money representation, EGP, and the rule that `receiptReference` is absent unless `state` is `COMPLETED`.

Java validation and business orchestration remain responsible for rules that are not fully expressible in the wire schema: exact monetary arithmetic (`total = principal + fee`, positive principal and bounded database precision), trimming and ISO-control rejection for subscriber text, service-specific subscriber rules, authenticated quote/payment ownership, safe result-code classification, quote freshness, and transaction/state invariants.

### Correlation

`X-Correlation-Id` is an optional request header carrying a non-nil UUID. Accept and echo a valid value or generate a server-side UUID when absent. Reject malformed or nil values with 400. Proposed error handling generates a fresh diagnostic UUID rather than echoing an invalid value. Propagate accepted/generated IDs through application services, audit and appropriate logs.

Correlation IDs are diagnostic. Authentication credentials, payment references, provider correlations and idempotency keys remain separate.

### Safe errors

The Problem Details body uses standard `type`, `title`, `status`, `detail` and optional `instance` members with these extensions.

- `code`: stable PayLink-safe machine code;
- `correlationId`: diagnostic correlation;
- `violations`: bounded validation details.

Errors must not expose exception names, SQL, stack traces, password/session material, internal account/wallet IDs, provider evidence, raw provider responses, or unclassified provider reason text.

| Condition | HTTP | Safe code or body |
|---|---:|---|
| Malformed JSON / structural validation | 400 | `VALIDATION_FAILED` with safe violations |
| Missing/invalid session | 401 | `AUTHENTICATION_REQUIRED` |
| Authenticated actor has a disallowed role | 403 | `FORBIDDEN` |
| Active account block for new payment admission | 403 | `ACCOUNT_BLOCKED` |
| Unknown active service, or quote/payment absent from owned scope | 404 | `NOT_FOUND` |
| Provider definitively refuses inquiry | 422 | `InquiryProblem { failure: REFUSED, reasonCode }` |
| Inquiry unavailable or timed out under D31 | 503 | `InquiryProblem { failure: UNAVAILABLE, reasonCode }` |
| Same payer/key with changed intent | 409 | `IDEMPOTENCY_CONFLICT` |
| Payer has no usable personal wallet | 409 | `PAYER_WALLET_MISSING` |
| Quote expired | 410 | `QUOTE_EXPIRED` |
| Quote requires reconfirmation | 409 | `RECONFIRMATION_REQUIRED`. Exact trigger remains contract work. |
| Unexpected failure | 500 | `INTERNAL_ERROR` with no internal detail |

### Complete payment failure and outcome mapping

Replay resolution must occur before quote expiry and before any new-admission rule. Therefore an identical replay returns the existing resource even if the original quote is now expired or the payer is now blocked; changed intent still fails before new effects.

| Source / condition | Resource exists? | HTTP and body | Implementation notes |
|---|---|---|---|
| Authentication missing, invalid, expired or revoked | No new resource | `401 AUTHENTICATION_REQUIRED`, with Bearer challenge | D16 opaque database session. Coordinate implementation with Sama. |
| `PaymentFailure.FORBIDDEN` caused by a disallowed role | No new resource | `403 FORBIDDEN` Problem Details | Enforce the role before scoped lookup. |
| `PaymentFailure.NOT_FOUND` | No new resource | `404 NOT_FOUND` Problem Details | Payer-scoped quote lookup gives the same response for absent and out-of-scope resources. |
| `PaymentFailure.ACCOUNT_BLOCKED` | No new resource | `403 ACCOUNT_BLOCKED` Problem Details | Rejected under the locked Accounts snapshot before quote lookup or payment creation. |
| `PaymentFailure.QUOTE_EXPIRED` | No new resource | `410 QUOTE_EXPIRED` Problem Details | Identical replay resolves before expiry is checked. |
| `PaymentFailure.RECONFIRMATION_REQUIRED` | No new resource | `409 RECONFIRMATION_REQUIRED` Problem Details | Exact trigger needs owner coordination under D30. |
| `PaymentFailure.PAYER_WALLET_MISSING` | No new resource | `409 PAYER_WALLET_MISSING` Problem Details | Applicable payer-state conflict. |
| `PaymentFailure.IDEMPOTENCY_CONFLICT` | Existing key for a different quote, no new resource | `409 IDEMPOTENCY_CONFLICT` Problem Details | No new attempt or financial, provider, commission or audit effects. |
| Active admission block before payment creation | No new resource | `403 ACCOUNT_BLOCKED` Problem Details | Maps from `PaymentFailure.ACCOUNT_BLOCKED`. Replay, owned lookup and safe outcome resolution remain available. |
| Single-payment, daily-exposure or velocity rejection of a valid new request | New resource exists | `201 PaymentView`, `state=REJECTED`, with the D49-selected safe result code | Commit required attempt, history, audit and applicable block effects. |
| Insufficient funds for a valid newly admitted request | New resource exists | `201 PaymentView`, `state=REJECTED`, with `resultCode=INSUFFICIENT_FUNDS` | Preserve the attempt and rejection records. The provider is never called. |
| Identical payer/key/intent replay | Existing resource exists | `200 PaymentView` and original `Location` | Uses `PayResult.disposition=REPLAYED`; no new side effects |
| Definitive provider failure after hold | New resource exists | `201 PaymentView` for a new request, normally current `state=REFUNDED` after guarded `FAILED -> REFUNDED`; `200` on replay | Release exactly once; never expose raw provider reason or evidence |
| Provider pending, timeout or ambiguous outcome | New resource exists | `201 PaymentView`, current `state=UNKNOWN`; `200` on replay | Funds remain held; polling GET performs no provider action |
| Confirmed provider success | New resource exists | `201 PaymentView`, `state=COMPLETED`, optional customer-safe receipt; `200` on replay | Receipt remains optional and is forbidden in every other state |
| Unexpected internal failure | Depends on committed state | `500 INTERNAL_ERROR` Problem Details, no internal detail | Must not mislabel an uncreated request as `201` |

`PaymentUseCases.Error` currently contains seven values, including the distinct `ACCOUNT_BLOCKED` admission failure. Wallet and provider contracts contain internal failures, but orchestration must translate them into the approved Payment outcome/error surface rather than leaking their enums or raw messages. Every public `reasonCode` and `resultCode` must pass the token constraints and an approved customer-safe allowlist.

### Customer-safe code policy

The initial allowlist direction separates HTTP `ProblemDetails.code` from persisted `PaymentView.resultCode`. `ACCOUNT_BLOCKED` is the public admission problem and maps from the existing Fraud block reason. Fraud limit and velocity reasons already use `DAILY_LIMIT_EXCEEDED`, `PAYMENT_BELOW_MINIMUM`, `PAYMENT_ABOVE_MAXIMUM` and `VELOCITY_LIMIT_EXCEEDED`. Apply D49 precedence before publishing one of them. The current Payment slice uses `INSUFFICIENT_FUNDS` for the Wallet outcome. These five codes describe admitted `REJECTED` payments.

Translate a classified definitive biller decline into `BILLER_DECLINED`. Translate an identified payment submission timeout into `BILLER_TIMEOUT` while retaining `UNKNOWN`. ElectroCo can report a timeout as `ambiguous-provider-response`. That internal reason alone does not prove a timeout, so the implementation needs reliable classification. Omit the optional result code when no reviewed mapping applies. Inquiry refusal and unavailability have their own `InquiryProblem.reasonCode` classification. The complete allowlist and adapter mappings still need review against the implementation.

## Endpoint behavior

### Bill inquiry

Request fields match `InquiryCommand`: `serviceId` and `subscriberFields`.

The future application service must:

1. derive the payer from the authenticated context;
2. require an active service and obtain its biller/provider route through `CatalogPort`;
3. validate the supplied map against the service's `SubscriberField` definitions;
4. invoke the provider inquiry outside financial locks under D31 and return unavailable on timeout;
5. on a quoted positive EGP principal, call `FeePort.quote` on the Cairo business date;
6. persist an immutable payer-owned five-minute quote containing provider and pricing evidence internally;
7. return only `quoteId`, `serviceId`, principal, fee, total, and `expiresAt`.

Provider evidence is mandatory internally for a quoted/refused ElectroCo observation but never appears in the public response. Inquiry performs no hold, payment insert, fraud attempt, or payment submission.

### Execute payment

Request fields match `PayCommand`: `quoteId` and `idempotencyKey`.

Required ordering:

1. authenticate and establish payer scope;
2. under coordinated payer admission, resolve replay by payer/key/accepted `QuoteId` before expiry, block or any new effects. AH-008 must return a reliable create-versus-replay disposition;
3. validate quote ownership and expiration using the immutable server snapshot;
4. inspect the locked payer snapshot and reject an active block before payment creation or attempt recording;
5. resolve the personal wallet, persist the logical payment, record a qualifying attempt once and evaluate Fraud rules;
6. after Fraud approval, hold principal plus fee. Persist `REJECTED` when Fraud rejects or funds are insufficient;
7. persist/commit the dispatch claim before provider HTTP and release financial locks;
8. submit the provider request once with stable correlation;
9. apply authoritative outcome through guarded Payment transitions;
10. capture on confirmed success, or release exactly once after confirmed failure; retain held funds for UNKNOWN;
11. append required audit facts in the relevant transactions.

Different payers may reuse a key independently. A different key for the same payer follows normal admission, including any existing quote-consumption requirements. Preserve the fingerprint columns. The current `PayCommand` needs only `QuoteId` comparison. Revisit request identity if the command gains additional intent-bearing fields.

Provider `PENDING` or `UNCERTAIN` is mapped to `UNKNOWN`, not `FAILED`. A live payment timeout does not release funds. Failed payment release is represented by the required `FAILED -> REFUNDED` lifecycle, distinct from the deferred optional refund of a completed payment.

### Get payment

The path value maps to `PaymentReference`. The future query must enforce payer ownership and return the current persisted `PaymentView`.

It must be side-effect free:

- no provider submission or redispatch;
- no provider status inquiry merely because the client polls;
- no recovery scheduling;
- no state transition;
- no hold/capture/release;
- no receipt unless the state is `COMPLETED` and the adapter classified it customer-safe.

## Java compatibility matrix

| HTTP schema/convention | Java source | Compatibility |
|---|---|---|
| `InquiryRequest.serviceId` | `InquiryCommand.serviceId` / `CatalogPort.ServiceId` | Exact non-nil UUID wrapper |
| `InquiryRequest.subscriberFields` | `InquiryCommand.subscriberFields` | Exact map; 1–16 entries, token keys, trimmed UTF-8 values up to 128 |
| `OfferedQuote` | `OfferedQuote` | Exact six fields; public response excludes internal evidence and owner |
| Inquiry refusal/unavailability | `InquiryProblem`, `InquiryFailure` | Exact `failure` and `reasonCode`. D40 maps refusal to 422 and unavailability to 503. |
| `PayRequest` | `PayCommand` | Exact `quoteId` and `idempotencyKey`; no server-owned fields |
| `PaymentView` | `PaymentView` | Exact reference/state/money/result/receipt fields |
| Execute admission disposition | `PaymentUseCases.pay → PayResult` | `CREATED`/`REPLAYED` is available; AH-011 must return it only after complete admission composition commits |
| State enum | `PaymentState` | All eight values preserved verbatim |
| Reference/reason tokens | `ContractValues.token` | Same grammar and maximum lengths |
| Money | `Money`, `ContractValues.egp/total` | String wire amount prevents floating point; EGP and scale constraints retained |
| Authentication actor | `ActorContext.Authenticated` | Server-derived from the validated persisted opaque session by the implemented Bearer filter |
| Correlation | `ActorContext.correlationId` | D40 requires validation, generation when absent, propagation and response header. |
| Provider uncertainty | `BillerAdapter.ResultKind.PENDING/UNCERTAIN` | Public state UNKNOWN; no evidence/raw response exposed |
| Customer-safe receipt | `PaymentView.receiptReference` | Optional and legal only for COMPLETED |
| Payment errors | `PaymentUseCases.Error` | All seven mapped above. The current admission service enforces role and payer-owned quote scope; payment orchestration, HTTP translation, and endpoints remain future work. |

The persistent admission seam is internal and unregistered pending AH-011 composition. It returns distinct `CreatedAdmission` context (the locked Accounts snapshot and one `admittedAt` instant) or `ReplayedAdmission` context (no new-admission snapshot or timestamp). The commit guard permits only `FUNDS_HELD` or `REJECTED` and checks ordered, contiguous, legal status-history transitions ending at the persisted status. It does not prove that a Wallet posting or Audit record exists. The concurrent payer/key recheck relies on PostgreSQL `READ COMMITTED` statement snapshots after a payer-lock wait.

## First-payment dependencies owned by teammates

These dependencies are not specified as Payment endpoints and this task does not finalize their contracts.

| Capability | Owner | Existing endpoint | Existing implementation | Minimum information Payment needs | Auth / decisions remaining |
|---|---|---|---|---|---|
| Customer registration | Sama | `POST /api/v1/accounts` | Registration service, Argon2 credentials, personal-wallet provisioning, and public HTTP adapter are implemented | Internal account ID, Customer role, BASIC verification, personal wallet provisioned | Password/session policies and verification mutation remain gated as documented above |
| Login/session | Sama | `POST /api/v1/auth/login`, `POST /api/v1/auth/logout` | Opaque-session lifecycle, digest-only persistence, validation, revocation, and stateless bearer filter are implemented | Trusted authenticated actor resolving current account ID, persisted role, and correlation | E03/E04 defaults await instructor confirmation; E02/E05 are unspecified and E06 lockout is disabled |
| Wallet funding | Sama | `POST /api/v1/agents/cash-top-ups` for D47 | Atomic Agent-to-Customer transfer is implemented with paired ledger postings, audit, and idempotency; customer card funding depends on PR #46 | Successful idempotent funding before payment; no credit on uncertainty | Card funding requires the merged CardFundingService; current API does not invent provider calls or limits |
| Wallet balance/history | Sama | `GET /api/v1/wallet/balance`, `GET /api/v1/wallet/movements` | Ledger-derived balance and owner-scoped history adapters are implemented | Available and held EGP values and stable paginated movement history | Only Customer/Agent own-wallet reads are exposed |
| Biller/service discovery | Basmala | None | `CatalogService`, persistence and subscriber definitions are merged | Active `serviceId`, biller display/routing data, required subscriber fields | Authenticated Customer/Agent; browse response and seed/admin contract owned by Basmala |

Additional internal dependencies are Sama's real `WalletPort` hold/capture/release and Basmala's biller-code adapter resolver plus executable ElectroCo catalog/fee data.

## Illustrative first ElectroCo payment

All values below are illustrative and do not claim that the Payment journey currently runs. Registration, Login, and Wallet read paths are implemented on this branch. Card funding is blocked on PR #46; Catalog and Payment operations remain teammate-owned future integration.

Consistent data:

| Name | Value |
|---|---|
| Service | `11111111-1111-4111-8111-111111111111` |
| Meter | `1234567890` |
| Quote | `22222222-2222-4222-8222-222222222222` |
| Idempotency key | `demo-payment-001` |
| Payment reference | `PAY-20261213-000001` |
| Principal | EGP 350.00 |
| Fee | EGP 2.50, illustrative electricity rule |
| Total | EGP 352.50 |

Sequence:

1. Register a Customer through `POST /api/v1/accounts`.
2. Login through `POST /api/v1/auth/login` and obtain an opaque bearer session.
3. The customer card top-up step cannot run until PR #46's CardFundingService merges and is integrated. D47 cash top-up is available only to a pre-provisioned Agent and does not substitute for customer card funding.
4. Discover the active ElectroCo electricity service through Basmala's future Catalog API.
5. Call `POST /api/v1/payments/inquiries` with the service ID and meter number.
6. Review the returned EGP 350.00 principal, EGP 2.50 fee, EGP 352.50 total and five-minute expiry.
7. Call `POST /api/v1/payments` with the quote ID and `demo-payment-001`.
8. Call `GET /api/v1/payments/PAY-20261213-000001`; this read does not trigger provider work.
9. Verify the wallet balance/history through `GET /api/v1/wallet/balance` and `GET /api/v1/wallet/movements`.

### Identical replay

Repeat the exact Pay request with the same authenticated payer, quote and key. The response is `200` with the original reference and current state, including after expiry or a later block.

### Conflicting key

Submit the same payer/key with a different quote. The response is `409 IDEMPOTENCY_CONFLICT` with no new payment, attempt, hold or provider request.

### Expired quote

Submit a new payment after `expiresAt`. The response is `410 QUOTE_EXPIRED`. The client must perform and review a new inquiry.

### Insufficient funds

For a valid newly admitted request, persist the payment and return `201` with `state=REJECTED` and `resultCode=INSUFFICIENT_FUNDS`. Preserve the qualifying attempt and omit provider submission.

### Fraud rejection

A valid newly admitted request rejected for a limit or velocity returns `201 REJECTED` with the D49-selected safe reason. Keep the applicable internal reasons and block effects private. An already-active block returns `403 ACCOUNT_BLOCKED` before payment or attempt creation.

### Provider timeout

The new payment returns its current state as `UNKNOWN`. Held funds remain held. The response contains no provider evidence. A later GET returns only the persisted current state and does not itself initiate a status inquiry. Scheduled recovery may later update the state through the separate guarded outcome path.

## Semantic validation

Validation ran on 13 December 2026 in an isolated temporary Node environment outside the application dependency tree.

- Validator: Redocly CLI `2.91.0`, OpenAPI 3.1-aware built-in recommended rules.
- Command: `D:\Projects\PayLink\target\paylink-approved-validation\node_modules\.bin\redocly.cmd lint docs/api/openapi.yaml --format stylish` from the API worktree.
- Result: exit `0`; valid OpenAPI 3.1. Two warnings remain: no authoritative `info.license` and localhost development URL.
- Focused schema validator: AJV `8.17.1` in JSON Schema 2020-12 mode with `ajv-formats 3.0.1` and `js-yaml 4.1.0`.
- Command: `node D:\Projects\PayLink\target\paylink-approved-validation\validate-contract.cjs docs/api/openapi.yaml`
- Result: exit `0`; `PASS: 150 assertions, including 31 request/response examples`. Coverage includes operation IDs/status sets, payment outcomes, all states, receipt rules, UUIDs, tokens, decimal-string EGP constraints, client-field rejection and auth/headers.

Validator files were temporary and did not alter application dependencies.

## CI validation

AH-CI-01 keeps the contract checks in the repository so CI does not depend on temporary files. The
`tools/openapi-validation` development package pins Redocly CLI `2.91.0`, AJV `8.20.0`,
`ajv-formats` `3.0.1`, and `js-yaml` `4.3.3`. The workflow lints this OpenAPI 3.1 document with
Redocly's recommended rules and runs the retained AJV semantic and request/response example assertions.
Focused regression cases verify that unrelated valid paths are accepted and missing or incompatible required
Payment operations fail validation.
The validation tooling is a Node development tool, not an application runtime dependency. The known
missing-license and localhost-server warnings describe this planned contract and remain visible; no
meaningful lint rules are disabled to suppress them.

## Outstanding approvals and decisions

1. Instructor confirmation for E19 and existing grading questions, including manual blocks, Fraud policy and status-recovery timing.
2. Sama's session lifecycle and issuance details, remaining E02–E06 policies, Wallet integration and registration/login/funding/balance contracts.
3. Basmala's provider deadline configuration, safe outcome classification and Catalog contract. Review the complete customer-safe code allowlist with the implementing owners.
4. Coordinate changed-quote reconfirmation under D30, diagnostic UUID behavior for malformed headers, and verify transaction boundaries, 403/404 translation and concurrent admission.

## Recommended implementation sequence after approval

1. Sama finalizes authentication/session transport; Basmala finalizes discovery response and ElectroCo service fixture.
2. Ahmed integrates persistent AH-008 with AH-010E Fraud and AH-011 Wallet/Audit composition, preserving replay-first ordering and returning `PayResult` only after transaction completion.
3. Sama supplies real Wallet hold/capture/release and funding/balance capabilities.
4. Ahmed implements inquiry/quote composition behind `PaymentUseCases.inquire`.
5. Ahmed implements payment orchestration with provider I/O outside locks and guarded outcomes.
6. Add the three controllers and centralized RFC 9457 exception mapping.
7. Add authorization, validation, idempotency race, PostgreSQL, ElectroCo mock, and HTTP contract tests.
8. Publish runtime OpenAPI only after the implementation matches this reviewed contract.
