# AquaCo water payments · PROPOSED PayLink mock v1

This simulation is authorized for local development and testing only. Every wire detail and fixture below is proposed for review. External AquaCo specifications and production access remain unapproved. See [shared conventions, verification and open decisions](provider-mocks.md).

[Requirements](../requirements.md) §3.1.1, US-016 AC 3–4 and HC-03 establish SOAP-style XML over HTTP, a 2–4 second response and a definitive refusal above the bill. They do not specify WSDL, SOAP version, authentication, field names or codes.

## AQC-01 · proposed XML grammar and rationale

Use a namespaced, operation-specific XML document over HTTP. This exercises different field and error mappings without asserting a formal SOAP binding. The mock accepts UTF-8 `application/xml`. The namespace is `urn:paylink:mock:aquaco:v1`. Any prefix bound to it works. Use exactly one of each listed child in order. There is no SOAPAction, envelope, schema fetch, DTD, XInclude or extension negotiation. The following grammar defines the fixtures. Parentheses contain ordered child elements.

```text
SubscriberFields = (Field[name=token64]:text){1..16}
Principal        = decimal string with mandatory currency="EGP"
InquiryRequest   = (ServiceCode, Correlation, SubscriberFields)
PaymentRequest   = (ServiceCode, Correlation, SubscriberFields, Principal, QuotedEvidenceReference)
InquiryResponse  = (Status, ReasonCode, Correlation, ServiceCode, SubscriberFields,
                    Principal only for QUOTED, EvidenceReference)
PaymentResponse  = (Status, ReasonCode, Correlation, ServiceCode, SubscriberFields, Principal,
                    QuotedEvidenceReference, ProviderReference, EvidenceReference)
StatusResponse   = same children as PaymentResponse
Error            = error token
```

| Operation | Request | Response |
|---|---|---|
| Water subscriber and bill inquiry | POST `/v1/inquiries`, InquiryRequest with trace UUID | 200 InquiryResponse. A quote gives an exact amount and a registered evidence key. Refusal has no amount. |
| Single submission | POST `/v1/payments`, PaymentRequest with payment correlation | 200 PaymentResponse. Echo service, subscriber fields, correlation, amount and quote key. The internal transaction reference is `aq-` plus the correlation. |
| Status | GET `/v1/payments/{correlation}` without a body | 200 StatusResponse repeats the stored observation with its original evidence. Unknown correlation returns 404. |
| Health | GET `/health` | 200 JSON with `status` equal to `UP`. |

Example inquiry, using illustrative Catalog fields only

```xml
<aq:InquiryRequest xmlns:aq="urn:paylink:mock:aquaco:v1">
  <aq:ServiceCode>water</aq:ServiceCode>
  <aq:Correlation>00000000-0000-0000-0000-000000000001</aq:Correlation>
  <aq:SubscriberFields><aq:Field name="accountNumber">A&amp;B</aq:Field></aq:SubscriberFields>
</aq:InquiryRequest>
```

## AQC-02 · proposed outcome and fault fixtures

| Status and reason | Meaning and mapping |
|---|---|
| QUOTED / quoted | `InquiryKind.QUOTED` with a sample bill of 100.00 EGP from the ElectroCo test convention. Keep this fixture out of pricing and Catalog. |
| REFUSED / subscriber-not-found | `InquiryKind.REFUSED`, selected by the inquiry-only `X-Mock-Scenario: refused` header. |
| CONFIRMED / confirmed | `ResultKind.CONFIRMED` only for the quoted amount and bound evidence. |
| REJECTED / amount-exceeds-bill | `ResultKind.DEFINITIVELY_FAILED` when the submitted principal exceeds the registered bill. This covers the provider side of HC-03. |
| 400 INVALID_REQUEST, INVALID_QUOTE or QUOTE_MISMATCH | Invalid structure, wrong service/subscriber/quote or a lower amount. The mock has no partial payment contract. A lower amount yields no financial conclusion. |
| 404 STATUS_NOT_FOUND, 409 CORRELATION_REUSED, 503 PROVIDER_BUSY | Missing record, changed request or ambiguous service outage. None authorizes release. |

The mock delays ordinary POST replies by two seconds, the lower end of the brief's range. Health and lookup bypass the delay. `success` is the default scenario. `malformed` and `unavailable` corrupt the reply or return 503 after processing, so a subsequent status lookup can recover the registered observation. The adapter sends no scenario headers.

The StAX reader rejects unexpected namespaces, children, attributes, missing amounts, invalid currency, nested scalar content and extra roots. It disables DTD and external entity support, denies external DTD access and installs a rejecting resolver. It never loads a schema. The mock bounds and decodes UTF-8 before rejecting declarations and NULs ahead of ElementTree. Both sides preserve escapes, field names and values. The payment reference and quote key are internal. No provider token is automatically classified as a customer receipt.
