# Card Provider Mock and Wallet Funding Contract

Status: implementation contract for Finalization PR 2. It applies D20 and E08; it does not close the pending instructor clarification for AQ-03.

## Authority and open decisions

- AQ-03 means simulated card top-up is required; the brief does not specify limits, provider wire behavior, or failure simulation. The clarification register remains **Pending**.
- D20 authorizes a deterministic HTTP card mock with approve, decline, timeout, and a stable merchant reference. E08 requires status lookup by that same reference, no credit while uncertain, and prevention of duplicate charges and local credits.
- The existing confirmed-card Wallet operation is retained. It credits only the Customer wallet against `CARD_CLEARING`, with the existing audit and balanced double-entry movement. Agent cash transfers remain D47 and separate.
- Customer-only card eligibility follows the existing Wallet contract. No new agent card top-up capability is added. Instructor confirmation is still needed for the graded role policy and any future limits.
- The implementation rejects non-EGP, non-positive and over-precision amounts using the shared `Money` contract and `NUMERIC(18,2)` range. These are data-integrity rules, not instructor-approved business limits. No minimum or maximum top-up policy is invented.
- Only synthetic references matching `test_…` are accepted by the application flow. PAN, CVV and real credentials are neither accepted nor stored. This does not claim PCI DSS compliance.

## Provider protocol

The PayLink-owned adapter uses JSON over HTTP to the configured `CARD_PROVIDER_BASE_URL`.

`POST /v1/charges` request:

```json
{"merchantReference":"card-<uuid>","amount":"125.00","cardReference":"test_card_01"}
```

The `Idempotency-Key` header must equal `merchantReference`. The mock atomically binds the first request's amount and synthetic card reference to that key. An identical duplicate returns the original outcome and stable provider transaction reference; changed material returns HTTP 409. A valid authorization/charge is one combined provider operation, consistent with D20; no separate authorization-only financial step is invented.

Responses use `outcome` values `CONFIRMED`, `DECLINED`, or `UNKNOWN`. Confirmed responses carry a stable `providerTransactionReference`. `GET /v1/charges/{merchantReference}` returns the stored outcome or 404 when the mock has no record. The mock can be configured with `CARD_MOCK_SCENARIO=success|declined|invalid|temporary-failure|unknown|timeout-after-charge`; scenario selection is for local deterministic verification only. `/health` is available without exposing state.

The adapter configures `CARD_PROVIDER_CONNECT_TIMEOUT` (default `PT2S`) and `CARD_PROVIDER_RESPONSE_TIMEOUT` (default `PT4S`). A timeout, I/O failure, malformed response, HTTP 202, or provider 5xx is `UNKNOWN`; it is never translated to success or confirmed decline. HTTP 400 is a definitive no-charge rejection. Provider response content is validated before use; errors and request data are not logged.

## Wallet orchestration and recovery

`CardFundingService` accepts a trusted authenticated actor, customer account, amount, client idempotency key, and synthetic test reference. It does not accept a wallet ID or role from the request. Wallet resolves the actor-owned wallet and checks the Customer role and ownership.

Wallet reserves `top_ups` in a short database transaction before provider HTTP. The key is unique per destination wallet. An identical key, amount, and card-reference fingerprint returns the existing durable intent; changed request material conflicts. Only the SHA-256 fingerprint of the synthetic card reference is stored; no card reference/token is persisted. The generated merchant reference is stable for that intent. No database lock or transaction spans provider HTTP. Migration V14 adds the nullable per-card idempotency key, synthetic-reference fingerprint, and provider transaction reference, with uniqueness constraints, preserving existing cash and card history. V14 is intentionally ordered after PR #43 V12/V13.

- New intent: submit exactly once with its merchant reference as provider idempotency key.
- Confirmed provider result: Wallet stores the provider transaction reference, marks the top-up confirmed, posts the existing balanced `CARD_CLEARING`/`AVAILABLE` movement, and appends the success audit fact in one transaction.
- Decline: record `DECLINED` and its audit fact; never post a ledger movement.
- Timeout/unknown: record `UNKNOWN` and its audit fact; never post a ledger movement. Replaying the same client key queries the same merchant reference first.
- A status result of 404 permits another identical charge submission using the same key because this provider contract guarantees atomic idempotency. A known `UNKNOWN` outcome is not resubmitted. This avoids a blind retry of a potentially completed charge.
- If the provider confirmed but local posting failed, the reservation remains pending/unknown because the Wallet transaction rolled back. A repeat of the same logical request queries the provider and posts the confirmed result without creating another charge. Confirmed ledger posting is idempotent by merchant reference, and its movement operation key is a digest of that reference.

There is no background reconciler or public REST endpoint in this PR. Recovery runs when the same logical request is retried; PR 3 owns the protected REST route and may add operational scheduling after its contract is reviewed. Until then, unresolved records remain `UNKNOWN` and receive no unconfirmed credit.

## Verification boundaries and instructor confirmation

Tests prove the mock's atomic duplicate behavior, conflicting replay, timeout/status recovery and deterministic references; adapter mapping; and the service's confirmed-only credit and recovery without another charge. PostgreSQL tests cover durable intent, Wallet replay, audit, confirmed posting, and monetary balance behavior. The role/limits and public API acceptance criteria remain pending AQ-03 clarifications. Team decisions or technical safeguards in this document must not be reported as instructor approval.
