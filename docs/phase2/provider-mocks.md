> Unified stack update. The signed receiver invokes PaymentCallbackService. For matched payments, its transaction covers the receipt, terminal financial effects and audit. Receipt-only behavior below describes standalone PR #54.

# PR4 · PROPOSED PayLink provider simulations

The requester approved [AquaCo XML](aquaco-contract.md) AQC-01/02 and [TopUpNet JSON](topupnet-contract.md) TUN-01/02 for local simulations. These **PROPOSED PayLink-owned mock contracts** have no external provider approval. The [decision register](team-decisions.md) governs shared and production decisions.

## Decision resolution and security status

| Decision | Status and rationale |
|---|---|
| AQC-01/02 | User-approved mock implementation. Preserve the existing proposed XML schema, endpoint set, error/status mapping and AquaCo evidence fixture because they are independently executable and exercise the neutral adapter contract. No external AquaCo specification has been verified. |
| TUN-01/02 | User-approved mock implementation. Preserve the existing proposed JSON operations, 202 acceptance, asynchronous status fixture, event payload and TopUpNet neutral `PENDING` outcome. No external TopUpNet specification has been verified. |
| Neutral outcomes and isolation | User-approved. Continue mapping through `BillerAdapter`. Only the mock profile registers both adapters and the TopUpNet callback route. |
| Callback security direction | The requester endorsed the recommendation for team review. The signed envelope applies only to the TopUpNet mock. Callbacks remain receipt-only and never invoke Payment. |

### PROPOSED PayLink-owned mock callback authentication

The sender and receiver share one nonblank key from `TOPUPNET_MOCK_CALLBACK_SECRET` for this provider and environment. Use at least 32 UTF-8 bytes, without trimming or decoding. The overlay requires a value and CI generates a fresh random one. Only the TopUpNet mock and mock API need it. The mock profile excludes `prod` and `production`.

Send exactly one of each header. Use the values as received after HTTP header parsing.

| Header | Value |
|---|---|
| `X-PayLink-Mock-Timestamp` | UTC Unix seconds when sending, decimal ASCII matching `0` or `[1-9][0-9]{0,11}` with no leading zeroes. |
| `X-PayLink-Mock-Delivery-Id` | Case-sensitive `tn-event-` plus provider correlation. Must equal JSON `eventId`. |
| `X-PayLink-Mock-Signature` | `v1=` followed by the 32-byte HMAC-SHA256 digest in 64 lowercase hex characters. |

Define `F(x)` as the unsigned decimal ASCII byte count (no leading zeroes), one byte `0x3a`, then exactly x. The prefix ends with one LF byte. Concatenate the following parts with no additional bytes.

```text
ASCII("PAYLINK-MOCK-CALLBACK-V1") || 0x0a
|| F(timestamp) || F(deliveryId) || F("TopUpNet")
|| F("POST") || F("/api/v1/callbacks/topupnet") || F("application/json")
|| F(rawBody)
```

All fields before the body are ASCII. Sign the original UTF-8 JSON bytes including whitespace, up to 65,536 bytes. Require a single Content-Type matching `(?i)application/json(?:[ \t]*;[ \t]*charset=utf-8)?` in full. Both the bare media type and Spring's explicit UTF-8 form sign as `application/json`. Reject other parameters, query strings, alternate raw paths and content encodings. The route supplies the fixed provider identity. Host varies between Compose and loopback and carries no routing authority. Framing binds the request context and prevents field boundary ambiguity. ElectroCo V2 outbound body signing would omit this context.

Compare fixed-size digests using `MessageDigest.isEqual`. Accept only when the API clock in whole epoch seconds differs from the signed timestamp by at most the configured window (TOPUPNET_MOCK_CALLBACK_WINDOW, default PT5M) in either direction, including skew. This single proposed window limits the age of an attempt. The signed body’s `occurredAt` remains the original event time. Authentication proves possession of the mock key. Schema validation and public evidence hashes alone prove no sender identity.

* Missing, repeated, malformed, stale, excessively future or invalid authentication at the handler returns 401 with `UNAUTHENTICATED` before parsing or reserving the event. Oversize or malformed authenticated payloads return 400. HTTP routing may reject an unsupported method or media type earlier. Log no secrets, signatures or raw payloads.
* Sign each delivery attempt with its current timestamp. Keep the event ID and body stable so a later delivery can still deduplicate. There is no automatic retry schedule. V12 stores the first normalized receipt under the unique `(provider_code, event_id)` key. A matching normalized fingerprint returns 200 DUPLICATE. Different evidence returns 409 CONFLICT and preserves the first record. A first committed receipt returns 200 ACCEPTED. Storage errors must not acknowledge success.
* The mock retains event keys for the life of its append-only database. There is no independent expiry, including across key replacement. Previous unsigned test receipts have no trust marker. Use an isolated mock database and never promote those rows to trusted evidence.

**Proposed production requirements pending review.** Use independent provider and environment keys. Provision replacements securely, switch the signer after verifier rollout, bound the overlap for in-flight deliveries, then retire the old key. Revoke compromised keys immediately. Key selection, overlap length and revocation audit require agreement. The mock supports bounded overlap as detailed below. Preserve replay keys across rotation. Agree a retention period covering the full provider redelivery and dispute horizon before any purge.

Before any outcome, bind verified identity, correlation, transaction and evidence to the original payment. Atomically claim the event, classify duplicates or conflicts, record audit and commit the eligible Payment-owned operation or a durable handoff. Acknowledge only after commit. A failed transaction must leave the event retryable. A handoff consumer must use Payment idempotency so a crash, retry or concurrent status inquiry cannot double post. Duplicates and conflicts require audit without a second financial effect. The current receipt port has no such handoff or financial authority.

### Shared decisions still needed

| Topic | Requester recommendation | Confirmation still needed |
|---|---|---|
| Shared inbound callback security (D33/AQ-09) | HMAC-SHA256, constant-time comparison, signed timestamp and stable delivery ID, five-minute freshness, durable replay detection, environment secrets and Payment-owned outcome application. | Integration, Security, Payment and team/TA still need to confirm the envelope, skew, delivery identity, key lifecycle, replay retention, failure audit and atomic processing. |
| Payment mapping and recovery (#49) | Keep confirmed asynchronous acceptance in `SentToBiller`. Move uncertain submissions to `Unknown`. Preserve provider-neutral TopUpNet `PENDING`. | Ahmed owns the correction in #49 and confirmation of how accepted payments recover when callbacks are lost. Reuse Payment’s worker and status inquiries. |
| Catalog mapping | Catalog remains the authoritative service-to-provider source. | No production service mappings are embedded here. Registration remains mock-only until mappings are approved. |

## Running the three providers

Use an isolated local database with test values for the existing PostgreSQL variables. Set `TOPUPNET_MOCK_CALLBACK_SECRET` to a locally generated random value of at least 32 UTF-8 bytes before starting the overlay. Never reuse it outside this mock environment. Use Docker Compose with support for `!override` to keep the API on loopback. Run the Maven wrapper first to produce the application JAR. The examples assume a POSIX shell; use the Windows wrapper command and `$env:TOPUPNET_MOCK_CALLBACK_SECRET` in PowerShell.

```sh
./mvnw -B clean verify
python scripts/ci/provider_test_runner.py
docker compose -f docker-compose.yml -f docker-compose.mocks.yml config --quiet
docker compose -f docker-compose.yml -f docker-compose.mocks.yml up --build --wait
```

The overlay opts the API into Spring profile `provider-mocks`. Both adapters and callback controller are absent by default and excluded under `prod` or `production`. Use synthetic data only. The extra services publish no host ports. The API contacts `aquaco-mock:8082` and `topupnet-mock:8083`, and the latter calls `http://api:8080/api/v1/callbacks/topupnet`. ElectroCo retains its [V1 setup](electroco-v1-contract.md). Direct local launches use `AQUACO_BASE_URL` and `TOPUPNET_BASE_URL` with loopback defaults and those same ports. Positive `AQUACO_` and `TOPUPNET_` settings ending in `INQUIRY_TIMEOUT` and `PAYMENT_TIMEOUT` use D31 and the V1 status precedent (PT5S for inquiry, PT10S for submission and lookup). No retries are added.

For the bounded CI smoke run set `TOPUPNET_CALLBACK_DELAY_SECONDS=0` before startup. Set `COMPOSE_FILE` to the two filenames in order, separated by a colon on Linux or a semicolon on Windows. Export the same project name and database settings as the stack. Run `python scripts/ci/provider_smoke.py`. It exercises the internal network from the API container and checks a callback receipt in PostgreSQL. `ProviderMocksIT` exercises the Java adapters with the actual Python servers, Spring routing and real database constraints. These checks do not execute a financial payment.

## Shared proposed conventions and rationale

* **Selection.** Spring registers two implementations of `integration.api.BillerAdapter`. The existing `BillerAdapterRouter` strategy indexes exact, case-sensitive biller codes and rejects duplicates. Use AquaCo for water and TopUpNet for mobile. Catalog supplies service code and subscriber schema. The adapters preserve those values and the Payment module depends only on the neutral port. No IDs, pricing, seeds or business validation were added.
* **Request binding.** Inquiry uses the trace UUID, while payment and status share a separate stable `ProviderCorrelation`. Service, field names and payment correlation follow `ContractValues.token` up to 64 characters. Use 1–16 unique fields with nonblank canonical values up to 128 characters. Monetary inputs are positive decimal EGP strings with up to 16 integer and two fractional digits. No exponent, sign, extra leading zeros or rounding. Both mocks check quote ownership before storing a new payment.
* **Evidence.** Use `aq-q-` or `tn-q-` for inquiry and `aq-p-` or `tn-p-` for payment. Append the lower-case SHA-256 hex of the UTF-8 sequence of prefix, correlation, outcome, service, principal or empty string, quote reference or empty string, then each key and value in ascending key order. Join parts with one NUL and no trailing separator. This reproducible fixture key detects inconsistent echoes. It is public and conveys no sender identity. Payment responses also require the provider-specific reference derived from correlation. Customer receipt stays empty. Status can validate internal consistency and the requested correlation only. Its port has no original request for an independent amount check.
* **Failure containment.** The bounded HTTP client accepts loopback or the corresponding mock service and refuses an active database transaction. Use UTF-8 and a 64 KiB body bound for small fixtures. Redirects, unexpected HTTP/media types, missing fields, bad evidence, unknown outcomes, I/O errors and deadlines produce UNAVAILABLE on inquiry or UNCERTAIN on payment/lookup. No automatic financial failure or re-submission follows. No raw subscriber data or provider bodies enter error messages.
* **Replay and concurrency.** Each independent Python process keeps quotes and payments in memory under a lock. Same correlation plus identical service, fields, numeric amount and quote returns the original response. Changed intent returns 409. The first submission selects the scenario. Store before delaying, scheduling or writing a response. Status is read-only. Restarts lose fixtures and queued deliveries. This does not establish durable dispatch idempotency.
* **Receipt boundary.** Only PR #48's V12 append-only normalized receipt is persisted. The PostgreSQL unique provider/event index and normalized fingerprint distinguish first receipt, matching duplicate and changed evidence, even under concurrent delivery. The event ID is mandatory here, so the port's correlation fallback is unused. Only disposition is logged. Raw bytes, independent conflict history and financial audit facts are outside this receipt contract. The mock HMAC gates this mock-only route but does not authorize Payment outcomes.

## Decisions needed before production

AQC and TUN approvals cover the mocks only. D32 approves three mocks, D34 approves deduplication, and D28 preserves held funds in Unknown.

| Decision and evidence | Owner and alternatives | Recommendation, risk and blocked scope |
|---|---|---|
| AQC-01/02, US-016 and HC-03 | Basmala and team/TA. Mock implementation is user-approved. For any real AquaCo connection, provide formal SOAP/WSDL or REST specifications, credentials, official fault codes and status/replay guarantees. | Keep the current XML grammar and mappings confined to the mock. Real water charging, partial payment rules and definitive rejection authority remain blocked. |
| TUN-01/02, FR-14/15 and US-017 | Basmala with Catalog and Payment. Mock implementation is user-approved. For any real TopUpNet connection, provide official JSON forms, credentials, lookup guarantees, subscriber schema and source-of-amount/event-identity rules. | Keep the principal a test fixture and status observational. Production routing, quote and payment authority remain blocked. #50 has no provider-specific seed to copy. |
| AQ-09 / D33, instructor register pending | Basmala and security owner with TA. Review the exact mock proposal above and decide provider-specific production authentication. | The mock HMAC is implemented for tests only. Shared algorithm/canonicalization, headers, freshness, replay, key storage/rotation, failure handling and atomic outcome semantics remain unapproved. The production callback contract remains receipt-only. |
| D34 and US-017 | Basmala and Ahmed. Decide how to preserve and audit authenticated duplicates and conflicts, and how to bind events to the original Payment. | Keep mock receipts separate. Require atomic verified receipt, disposition, audit and eligible Payment outcome before enabling real callbacks. |
| D28, E12, AQ-15 and US-016 | Ahmed and Basmala with TA. Confirm the accepted state and how lookup or settlement resolves a missing callback. | Use #49’s recovery worker. A missed callback or failed lookup cannot establish non-payment. Combined financial verification remains open. |
| D31 / E19 and D30 / AQ-06 | Ahmed and Basmala. Confirm inquiry deadline and changed quote treatment with the instructor or revise the current baseline. | Retain configured D31 defaults and exact quote binding for tests. Reconfirm changed terms before live charging. |
| D36 / E13–14, PR3 #52 | Basmala and Payment owner. Agree independent source identity, completeness, revisions and whether settlement absence can ever prove failure. | Keep reporting separate until definitive evidence is defined. No format, matching engine or V13 change belongs to PR4. |

## Integration handoff

The verified stack starts at #48 `18116dfe8ff24de8a9d17347f94a68f59780d954`. The base has `PaymentInquiryService` with transaction propagation NEVER. Only its accepted quote is persisted after provider I/O. PR #49 owns the Payment state mapping and recovery integration. No Payment or Wallet imports are needed in Integration.

At [PR #49 commit 408cf56](https://github.com/ahmed4khaled/PayLink/pull/49/commits/408cf564d809f88d9a2077dbff20f1b71ff6b38e), dispatch persists the public payment reference as provider correlation. Recovery calls `inquireStatus` with that same value and checks its echo. The shared result and `PaymentUseCases.OutcomeEvidence` shapes match. `ProviderMocksIT` exercises both lookups and constructs status evidence without calling Payment. Both adapters expose #49’s `paymentSubmissionTimeout()` and `statusQueryTimeout()` using their existing configured HTTP payment bound for both calls.

The #49 dispatcher preserves PENDING, but `PaymentOutcomeProcessor` currently moves both PENDING and UNCERTAIN from SENT_TO_BILLER to UNKNOWN. Ahmed owns the mapping correction and lost-callback path. After integration, exercise the existing worker against a missing callback and race it against verified outcomes. Confirm one financial disposition and no resubmission. PR4 exercises receipts only.

PR3 #52 is a sibling on #48. Its `SettlementPort.SettlementRecordInput` uses exact amount and currency plus payment, correlation or transaction references. The mocks retain correlation, amount, currency, provider reference, evidence and observation time in their process. Provider identity comes from the selected adapter. PR4's neutral result carries correlation and evidence only alongside outcome/reason and optional customer receipt. A future mapper must join durable Payment quote/history with authoritative provider records and timestamps. PR3 currently matches correlation or PayLink reference, retaining the transaction reference only as evidence. No import or financial action is implied.

## Academic authorization and rotation

Ahmed authorized this HMAC envelope for academic mocks. No external contract
or production credential policy follows from this choice. Use a different random
TOPUPNET_MOCK_CALLBACK_SECRET per test environment. Set the API-only
TOPUPNET_MOCK_CALLBACK_PREVIOUS, TOPUPNET_MOCK_CALLBACK_ROTATION_START (UTC ISO
instant at whole seconds) and TOPUPNET_MOCK_CALLBACK_ROTATION_PERIOD (positive
whole-second ISO duration) together for rotation. Deploy the verifier before
switching the signer during overlap. The current key always verifies. The old key
verifies only from the inclusive start to the exclusive absolute end by receiver
time, even after restart. Remove all three settings to revoke it. The same
freshness window applies to both keys. Keep event receipts through rotation and
for the project lifetime. Never use these keys for outbound ElectroCo calls.
