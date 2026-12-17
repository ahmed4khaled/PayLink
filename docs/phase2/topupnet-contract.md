# TopUpNet mobile top-up · PROPOSED PayLink mock v1

The requester approved TUN-01/02 for mock implementation only. These PROPOSED PayLink-owned wire details have no external TopUpNet approval. The signed callback envelope is authorized for the academic mock only under D33. See [shared conventions and decisions](provider-mocks.md).

[Requirements](../requirements.md) §3.1.1, FR-14 and US-016/017 specify REST/JSON, an initial `accepted` and a later `success` or `failed` callback. D34 requires duplicate and conflict handling. The [clarification register](instructor-clarifications.md) leaves callback trust and loss unresolved.

## TUN-01 · proposed JSON grammar and rationale

Use UTF-8 `application/json` objects. All scalar fields are strings. All keys listed in each row are mandatory. Reject unknown or duplicate keys, trailing documents and coercions. `subscriberFields` is an object of validated string values. Reuse the ElectroCo V1 route layout and the Catalog map so the mock imposes no phone format, denomination or fee policy.

| Operation | Request | Response |
|---|---|---|
| POST `/v1/inquiries` | `traceId` (UUID), `providerServiceCode`, `subscriberFields` | 200 echoes these keys plus `outcome`, `evidenceReference`. Only `quoted` adds `principal` and `currency`. `refused` carries no amount. |
| POST `/v1/payments` | `correlation`, `providerServiceCode`, `subscriberFields`, `principal`, `currency`, `quotedEvidenceReference` | 202 echoes the six fields plus `outcome` = `accepted`, `providerTransactionReference` = `tn-` + correlation and `evidenceReference`. |
| GET `/v1/payments/{correlation}` | No body | 200 same nine fields as submission response with `pending`, `success` or `failed` and corresponding evidence. 404 for unknown correlation. |
| GET `/health` | No body | 200 JSON with `status` = `UP`. |

For example, this inquiry uses a test service and subscriber. The server provides the amount so the existing Payment inquiry path retains authority over the accepted quote.

```json
{
  "providerServiceCode": "mobile",
  "subscriberFields": {"account": "01234"},
  "traceId": "00000000-0000-0000-0000-000000000001"
}
```

`TOPUPNET_MOCK_PRINCIPAL` is a configurable positive EGP test fixture. Its default of 100.00 reuses the existing mock sample. The submitted amount must match that quote numerically. A 400 invalid-request, 404 status-not-found, 409 correlation-reused or 503 unavailable supplies no final evidence. A refusal at inquiry maps to REFUSED. Only a 202 with matching accepted evidence maps submission to PENDING. A final or unrecognized submission reply is UNCERTAIN. A lookup maps pending to PENDING, success to CONFIRMED and failed to DEFINITIVELY_FAILED. Lookups never advance mock state.

## TUN-02 · proposed delivery and receipt fixture

The mock schedules one completion after registering acceptance. It releases its state lock before any callback I/O. The default 120 seconds simulates the brief's minutes-later observation. CI sets the fixture delay to zero for fast smoke tests. This affects neither PayLink timeouts nor recovery. The worker records a UTC observation time once and delivers the same payload on duplicate delivery.

POST `/api/v1/callbacks/topupnet` accepts exactly this shape plus the three mock authentication headers defined in [the shared mock security proposal](provider-mocks.md#proposed-paylink-owned-mock-callback-authentication). The example evidence token illustrates its format. The mock supplies the actual final status evidence.

```json
{
  "correlation": "p-1",
  "eventId": "tn-event-p-1",
  "providerTransactionReference": "tn-p-1",
  "outcome": "success",
  "occurredAt": "2026-12-17T12:00:00.000000Z",
  "evidenceReference": "tn-p-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
}
```

Event ID is `tn-event-` plus correlation, tying one final event to a mock payment. The delivery ID header must exactly equal this field. Transaction reference must also agree. `occurredAt` is a positive four-digit year UTC timestamp ending in Z with zero to six fractional digits to fit PostgreSQL precision. It supplies no freshness guarantee. Only success and failed are valid. The controller fixes provider identity to TopUpNet, carries the supplied evidence reference, uses the outcome token as reason, and leaves PayLink payment reference absent. Invalid authentication returns 401 before receipt insertion. Authenticated malformed envelopes return 400. The fixture does not check that a syntactically valid correlation exists in Payment, and it never changes Payment state.

The existing `BillerCallbackPort.record` receives a normalized authenticated mock observation. The reply contains only `disposition`. ACCEPTED and DUPLICATE return 200, CONFLICT returns 409, INVALID_CALLBACK returns 400. A receipt signifies storage only. The HMAC envelope is a PayLink test fixture, not a provider-approved protocol. Keep this endpoint isolated from production and from any financial processor.

| X-Mock-Scenario | Behavior |
|---|---|
| success, failed | Finalize once with the selected outcome. The default is success. |
| refused | Inquiry refusal only. |
| pending, missing | Leave pending indefinitely, or finish successfully while suppressing delivery. |
| duplicate, delayed | Send identical bytes twice, or finish at twice the configured fixture delay. |
| conflict, invalid-correlation | Follow success with a different outcome for the same event, or send a mismatched correlation. The stored status remains success. |
| unavailable, malformed | Send 503 or invalid JSON. Submission has already been recorded, making blind retries unsafe. |

Only server configuration sets the destination. `TOPUPNET_CALLBACK_URL` permits HTTP to the Compose API or loopback, an explicit port and the exact callback path. Each delivery uses the same event ID and body but a newly signed current timestamp, allowing a matching retry to deduplicate after the previous signature ages out. The client uses a direct connection without redirects, request-supplied destinations or automatic retry. Its I/O bound reuses the ten-second mock HTTP budget. Delivery failure preserves status for independent query. D33/AQ-09 and E12 remain open.
