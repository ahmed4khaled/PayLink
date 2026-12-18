# ElectroCo V2 provisional PayLink mock contract

**Status: USER-APPROVED PROVISIONAL MOCK/TEST PROTOCOL.** This is a PayLink-owned fixture authorized for mock and test use. It is not an approved ElectroCo external API specification, instructor approval, or team approval. Production activation remains disabled pending external contract and credential approval.

## Decisions and source

Repository design docs assign ElectroCo V2 renamed fields, piaster amounts, and signed requests to the ElectroCo adapter (`docs/design/architecture.md`, `modules.md`, `design-patterns.md`, and `traceability.md`). The official wire details were absent. The user explicitly approved this provisional protocol: REST/JSON, EGP integer piasters, 1 EGP = 100 piasters, HMAC-SHA256 over exact raw body bytes, lowercase hex, `X-ElectroCo-Signature`, environment-only secret, constant-time mock verification, and mock-profile-only V2 selection.

The user approval does not establish provider, instructor, or team approval. Consolidation added GET status authentication over method and path. POST signatures remain body-only. Neither mock signing form claims timestamp freshness or replay protection, and neither resolves callback security (D33/AQ-09), key rotation, or production credential management.

## V1 to V2 mapping

| V1/provider-neutral field | V2 wire field | Rule |
|---|---|---|
| `providerServiceCode` | `serviceCode` | Exact token mapping |
| `meterNumber` | `subscriberId` | Existing subscriber identity |
| inquiry `traceId` | `requestId` | Stable inquiry correlation |
| `correlation.value` | `correlationId` | Stable payment/status correlation |
| `principal` (`Money`, EGP decimal) | `amountPiasters` (JSON integer) | Exact multiply by 100; reject fractional piaster and overflow |
| `quotedEvidence.reference` | `quoteReference` | Binds submission to inquiry evidence |
| V1 response `outcome` | V2 response `result` | Same provider-neutral outcome tokens |
| V1 `reasonCode` | V2 `reason` | Token, no raw provider message |
| V1 `receiptReference` | V2 `receiptId` | Optional customer-safe receipt on confirmed success |
| evidence `reference` | `providerReference` | Stable provider evidence reference |

## Endpoints and schemas

All JSON bodies are UTF-8. The mock listens on the existing ElectroCo service/container and preserves V1 routes.

### Inquiry

`POST /v2/bills/inquiry` requires a body signature. Request:

```json
{"serviceCode":"electricity","subscriberId":"0012345678","requestId":"trace-1"}
```

Quoted response has integer `amountPiasters` and evidence whose `operationData` contains the same service/subscriber and decimal-string piasters:

```json
{"result":"QUOTED","reason":"quoted","amountPiasters":10000,"evidence":{"providerReference":"v2-ev-…","operation":"INQUIRY","correlationId":"trace-1","result":"QUOTED","operationData":{"serviceCode":"electricity","subscriberId":"0012345678","amountPiasters":"10000"}}}
```

`REFUSED` carries no amount and has evidence for service/subscriber. `UNAVAILABLE` maps to provider-neutral `UNAVAILABLE` and needs no evidence. Unknown or malformed results are rejected as unavailable.

### Payment

`POST /v2/payments` requires a body signature. Request:

```json
{"correlationId":"payment-1","serviceCode":"electricity","subscriberId":"0012345678","amountPiasters":10000,"quoteReference":"v2-ev-…"}
```

Response fields are `correlationId`, `result`, `reason`, `operationData`, optional `evidence`, and optional confirmed-only `receiptId`. Results map to existing `CONFIRMED`, `DEFINITIVELY_FAILED`, `PENDING`, and `UNCERTAIN`. Definitive results require evidence. Reusing a correlation with different operation data returns HTTP 409; matching replay returns the recorded result. The mock validates the quote reference against its inquiry data.

### Status

`GET /v2/payments/{correlationId}` returns the stored payment response without resubmitting. Missing references return 404. In the consolidated mock each GET signs the UTF-8 bytes of GET, one LF, and the exact request path including correlation. The mock rejects missing or invalid signatures. This extends the PR #55 fixture to satisfy section 2.4. POST signatures remain over exact body bytes. There is no freshness or replay guarantee. The adapter rejects production profiles and remote V2 hosts.

## Signing and money

For body-bearing V2 requests, calculate `HMAC-SHA256(secret UTF-8 bytes, exact serialized request body bytes)`, encode lowercase hexadecimal, and send it as `X-ElectroCo-Signature`. The Java adapter serializes once and signs/transmits that same byte array. The mock rejects missing, malformed, wrong, or body-mismatched signatures using constant-time comparison. Secrets are read from `ELECTROCO_V2_MOCK_SIGNING_SECRET`; there is no default/fallback secret and the value must not be committed or logged.

Money conversion uses exact `BigDecimal`: EGP × 100 must produce an integral value and fit a signed Java `long`. Reverse conversion accepts positive integer piasters. No floating-point arithmetic or rounding is used. Existing `BillerRequest` validation continues to govern payment principal.

## Version selection, activation, and compatibility

`ElectroCoAdapterSelection` contributes exactly one adapter with the existing catalog routing code `ElectroCo`. `ELECTROCO_VERSION` selects `v1` (default) or `v2`; unsupported values fail startup. V2 selection additionally requires the explicit Spring profile `electroco-mock` and a nonempty signing secret. V1 remains its existing adapter and wire behavior. Payment and Catalog contracts are unchanged.

Compose keeps the existing `electroco-mock` service and V1 routes. V2 is opt-in by setting the version, mock profile, and a private environment secret. The example environment leaves the secret blank. This body-signing protocol is not production authentication; production V2 activation remains out of scope until the external contract is approved.

## Callback, lifecycle, and integration boundaries

Inbound callback receipt remains receipt-only. Receipt deduplication is not callback-origin authentication, and unverified callbacks cannot mutate Payment. No HMAC callback scheme or freshness window is inferred from request signing. Payment state transitions remain Payment-owned. Adapter HTTP is performed in adapter methods and does not add database transaction behavior. Provider status lookup only queries existing correlation.

The current PR #56 candidate integrates ElectroCo V1/V2 mocks with AquaCo, TopUpNet, Payment orchestration and settlement/reconciliation modules. Full PostgreSQL, RabbitMQ, provider and security tests run on the integrated candidate. E13 settlement finality, E14 file revision semantics, and D35 discovery/scope/authorization detail remain subject to their repository decisions and owner review.

## Implementation files

- `src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV2Adapter.java`
- `src/main/java/com/paylink/paylink/integration/electroco/ElectroCoV2Money.java`
- `src/main/java/com/paylink/paylink/integration/electroco/ElectroCoRequestSigner.java`
- `src/main/java/com/paylink/paylink/integration/electroco/ElectroCoAdapterSelection.java`
- `mocks/electroco-v1/server.py` and `test_server.py`
- `docker-compose.yml`, `.env.example`

## Local verification evidence (18 December 2026)

- `python -m unittest -v test_server.py` in `mocks/electroco-v1`: 10 passed, 0 failures/errors/skips, including V1 callback/quote/payment scenarios and V2 signature, amount, inquiry, payment, and status cases.
- `mvnw.cmd -Dtest=ElectroCoV2AdapterTests,ElectroCoAdapterSelectionTests,ElectroCoV2MoneyTests,ElectroCoRequestSignerTests,ElectroCoV1AdapterTests test`: 17 passed, 0 failures/errors/skips.
- Docker Compose built `paylink-electroco-v1-mock:local`; the isolated container returned `/health` = `UP`, then accepted a signed V2 inquiry and returned `QUOTED` with `10000` piasters. The temporary Compose project was stopped and removed.
- `mvnw.cmd checkstyle:check`: 0 violations.
- Full `mvnw.cmd verify` ran 342 unit tests (all passed) and 203 PostgreSQL/Testcontainers integration tests. Three assertions in the unrelated `AccountPersistenceAdapterIT` failed on this base; no integration test errored or skipped. The complete command therefore failed during Failsafe.
- `mvnw.cmd -DskipITs verify` then passed packaging, all 342 unit tests, Checkstyle, and the configured JaCoCo gate. Domain line coverage in the report was 96.47% (546 covered / 20 missed). The prior integration-test failures remain reported separately and are not waived.
- Hosted CI has not run for these changes.

## Outstanding approval and limitations

External ElectroCo endpoint/schema compatibility, production signing details and credential lifecycle are still unapproved. POST body signatures do not authenticate method or path; neither POST nor GET signing includes freshness or replay protection. Callback authentication remains unresolved separately. V2 remains disabled unless the explicit mock profile and environment configuration are supplied. Cross-language tests use deterministic test-only secret material and do not establish production security.
