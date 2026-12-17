# ElectroCo V1 internal contract

This is the PayLink-owned contract for the ElectroCo V1 adapter and its independent mock. It is not an API specification published or approved by ElectroCo. Original project requirements are identified separately from internal wire choices.

## Approved project behavior

- ElectroCo is the electricity provider. Inquiry and payment use REST/JSON; a normal payment is confirmed immediately and the expected response is under one second (`requirements.md` §3.1.1; `docs/design/modules.md` §2.4).
- A live payment that takes 12 seconds enters Payment's `Unknown` state after the general 10-second live-biller timeout; held funds remain held (`requirements.md` §3.2 and HC-02; D28). The adapter does not own payment state or wallet movements.
- Status inquiry uses the original `ProviderCorrelation` and never resubmits (`BillerAdapter`; D28).
- ElectroCo V1 must remain runnable when V2 is introduced (D37). V2 field names, piaster representation and signing are outside this contract.

Everything below under “Internal wire contract” is a PayLink mock/adapter decision based on the approvals for this task, not an external ElectroCo specification.

## Internal wire contract

Base URL is configured with `ELECTROCO_V1_BASE_URL`; the local default is `http://localhost:8081`. JSON uses UTF-8 and `application/json`. Amounts are decimal strings in EGP, with at most two fractional digits. The mock listens on port 8081.

### Inquiry

`POST /v1/inquiries`

Request:

```json
{
  "providerServiceCode": "electricity",
  "meterNumber": "0012345678",
  "traceId": "00000000-0000-0000-0000-000000000001"
}
```

`meterNumber` is read from `BillInquiry.subscriberFields["meterNumber"]`; absence is an invalid adapter input. The adapter forwards the service code and trace UUID without changing them.

Response body for `QUOTED`:

```json
{
  "outcome": "QUOTED",
  "principal": "100.00",
  "reasonCode": "quoted",
  "evidence": {
    "reference": "<unique-reference>",
    "operation": "INQUIRY",
    "correlation": "00000000-0000-0000-0000-000000000001",
    "result": "QUOTED",
    "operationData": {
      "providerServiceCode": "electricity",
      "meterNumber": "0012345678",
      "principal": "100.00"
    }
  }
}
```

The mock also returns `REFUSED` with no `principal` and a registered evidence record, or `UNAVAILABLE` with no principal/evidence. Their `reasonCode` values are stable mock codes (`meter-not-found`, `provider-unavailable`). The adapter maps them to the corresponding `InquiryKind`. Inquiry timeout is configurable with `ELECTROCO_V1_INQUIRY_TIMEOUT`, with the Ahmed-approved D31 implementation default of five seconds. Timeout maps to `UNAVAILABLE`, creates no quote, and does not retry. E19 instructor confirmation remains pending; no claim is made that the academic requirement is settled.

### Submit

`POST /v1/payments`

Request:

```json
{
  "correlation": "payment-0001",
  "providerServiceCode": "electricity",
  "meterNumber": "0012345678",
  "principal": "100.00",
  "quotedEvidenceReference": "<inquiry-evidence-reference>"
}
```

Response body:

```json
{
  "outcome": "CONFIRMED",
  "correlation": "payment-0001",
  "reasonCode": "confirmed",
  "receiptReference": "receipt-0001",
  "operationData": {
    "providerServiceCode": "electricity",
    "meterNumber": "0012345678",
    "principal": "100.00",
    "quotedEvidenceReference": "<inquiry-evidence-reference>"
  },
  "evidence": {
    "reference": "<unique-reference>",
    "operation": "PAYMENT",
    "correlation": "payment-0001",
    "result": "CONFIRMED",
    "operationData": {
      "providerServiceCode": "electricity",
      "meterNumber": "0012345678",
      "principal": "100.00",
      "quotedEvidenceReference": "<inquiry-evidence-reference>"
    }
  }
}
```

The mock checks that `quotedEvidenceReference` exists in its registry, is an `INQUIRY`/`QUOTED` record, and has the same service, meter number and quoted principal. The inquiry's correlation is its `traceId`; the payment's correlation is a separate `ProviderCorrelation`. The public `BillerRequest` has no inquiry trace ID, so equality between these two different correlation values is not required or claimed. The payment evidence is bound to the submitted `ProviderCorrelation`.

### Status

`GET /v1/payments/{correlation}` returns the stored submit result, including the same correlation and evidence, and performs no submission. Unknown correlation returns HTTP 404; the adapter maps an unknown/unparseable status response to `UNCERTAIN`, since absence from the mock registry does not prove that a real provider did not process a payment.

An HTTP 404 for an unknown status correlation is absence of registry evidence, not proof that the original payment failed. The adapter maps it to `UNCERTAIN`; funds remain held and no automatic submit retry occurs.

### Evidence checks

Evidence references are unique registry keys. Every mock registry entry records reference, operation, correlation, result and operation data. Inquiry evidence is bound to the inquiry `traceId`; payment evidence is bound to the payment `ProviderCorrelation`. The mock rejects an unknown reference, a reference of the wrong operation, or quote evidence whose recorded data does not match the submit request.

The adapter requires evidence for `QUOTED`, `REFUSED`, `CONFIRMED` and `DEFINITIVELY_FAILED`, and checks its `operation`, correlation, result and operation data against the request and outcome before returning it. A mismatch cannot be returned as a definitive result: inquiry becomes `UNAVAILABLE`; submit/status becomes `UNCERTAIN`. `ProviderEvidence` carries only the reference into the existing public contract. These checks establish internal mock/response consistency, not cryptographic authenticity of an external provider.

### Callback boundary

ElectroCo V1 exposes a PayLink-owned callback route at `POST /api/v1/callbacks/electroco` for contract testing. The route accepts normalized callback fields: provider correlation, optional payment reference, event identity, provider transaction reference, event kind, reason code, optional occurrence timestamp and optional provider evidence reference.

`BillerCallbackPort` records an append-only normalized receipt and returns `ACCEPTED`, `DUPLICATE` or `CONFLICT`. Equivalent sequential or concurrent delivery is recorded once. A repeated event identity or no-event correlation with conflicting normalized content is not overwritten. Callback receipt recording does not apply a Payment transition, capture funds, release funds or post commissions.

This route has no approved HMAC signature, timestamp freshness, canonical signature serialization or replay-policy implementation. D33 remains proposed. A callback is not treated as cryptographically authenticated provider evidence until an approved security contract exists.

### Outcome mapping

| Wire `outcome` | Java result | Requirements |
|---|---|---|
| `QUOTED` | `InquiryResult(QUOTED, principal, evidence, reasonCode)` | Positive EGP principal and matching inquiry evidence required. |
| `REFUSED` | `InquiryResult(REFUSED, empty, evidence, reasonCode)` | Evidence required; no principal. |
| `UNAVAILABLE` | `InquiryResult(UNAVAILABLE, empty, empty, reasonCode)` | No evidence required. |
| `CONFIRMED` | `BillerResult(CONFIRMED, evidence, reasonCode, optional receipt)` | Same correlation and matching payment evidence required. Receipt optional. |
| `DEFINITIVELY_FAILED` | `BillerResult(DEFINITIVELY_FAILED, evidence, reasonCode, empty receipt)` | Same correlation and matching payment evidence required. |
| `PENDING` | `BillerResult(PENDING, optional evidence, reasonCode, empty receipt)` | Submission requires matching request-bound evidence, otherwise UNCERTAIN. Status is inconclusive and preserves state. |
| `UNCERTAIN` | `BillerResult(UNCERTAIN, optional evidence, reasonCode, empty receipt)` | Never treated as failure; no automatic resubmission. |

ElectroCo's documented normal payment behavior is immediate confirmation. Other payment outcomes above are mock contract scenarios for exercising the generic adapter contract, not claims about ElectroCo behavior.

### HTTP, transport and timeouts

- HTTP 200 carries a valid operation outcome. The mock uses HTTP 503 for the inquiry-unavailable scenario, HTTP 400 for malformed/invalid requests or mismatched evidence, HTTP 404 for an unknown status correlation, and HTTP 409 when a correlation is reused with different payment data. These are internal mock choices.
- Inquiry HTTP/network errors map to `UNAVAILABLE`; no payment is initiated by inquiry failure.
- Submit timeout, connection loss, HTTP 5xx, malformed response or correlation/evidence mismatch map to `UNCERTAIN` when delivery/processing cannot be ruled out. No such result maps to `DEFINITIVELY_FAILED`; the adapter never retries submit.
- Status transport/protocol errors map to `UNCERTAIN` using the requested correlation. Status lookup never resubmits.
- Submit and status-inquiry request deadlines use `ELECTROCO_V1_PAYMENT_TIMEOUT`, which defaults to 10 seconds. Subscriber inquiry has a separate configurable five-second default through `ELECTROCO_V1_INQUIRY_TIMEOUT`. Connect/read failure before the adapter can prove non-delivery is treated as ambiguous for submit.
- The payment dispatch stale threshold defaults to 15 seconds and must be strictly greater than `ELECTROCO_V1_PAYMENT_TIMEOUT`; application startup rejects an unsafe relationship. The recovery claim lease must also exceed that timeout. Stale dispatch recovery only moves the payment to `UNKNOWN`; it does not release funds or resubmit. A later status lookup remains bounded and uses the same provider correlation.
- When migrating a local `.env` from the previous configuration, replace a blank `ELECTROCO_V1_INQUIRY_TIMEOUT` with `PT5S` or remove the setting. Compose applies the five-second default to an empty value; direct application launches should not pass an empty duration.
- `reasonCode` values are protocol tokens, not raw provider messages; subscriber data and raw response bodies are not copied into errors.

## Deterministic mock scenarios

The caller selects a scenario using `X-Mock-Scenario`. No header means `success`.

| Scenario | Inquiry behavior | Submit behavior | Status behavior |
|---|---|---|---|
| `success` | Returns a registered quote for a nonblank meter. | Stores and returns `CONFIRMED` with receipt/evidence. | Returns stored result. |
| `refused` | Returns `REFUSED` with evidence. | Stores and returns `DEFINITIVELY_FAILED` with evidence. | Returns stored result. |
| `unavailable` | Returns HTTP 503 / `UNAVAILABLE`. | Accepts and stores `CONFIRMED`, then returns HTTP 503 to simulate an ambiguous response. | Returns stored result. |
| `pending` | Not applicable; returns the normal quote. | Stores and returns `PENDING`. | Returns stored `PENDING`. |
| `uncertain` | Not applicable; returns the normal quote. | Stores `UNCERTAIN` without definitive evidence. | Returns stored `UNCERTAIN`. |
| `delay-12s` | Returns the normal quote. | Stores `CONFIRMED` before delaying response 12 seconds. | Returns stored `CONFIRMED`. |

Scenario names and outcomes are project mock behavior, not official ElectroCo rules. The 12-second submit delay is specifically for verifying that the 10-second adapter deadline yields `UNCERTAIN`, after which a status inquiry with the same correlation can observe the stored result. The mock keeps its registry in memory; restarting it clears mock evidence and payment state.
