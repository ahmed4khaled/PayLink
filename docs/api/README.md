# PayLink API

The source contract is [openapi.yaml](openapi.yaml). Maven packages it for
springdoc, which serves the active contract at /v3/api-docs and through
/swagger-ui/index.html. Conditional routes follow the running profiles.
Supply the sender's bearer from Auth for protected routes. Mock TopUpNet
uses its signed envelope. See [the local demo](../../postman/README.md).

Catalog supplies the provider code and subscriber schema. Customer and Agent
payment lookup is owner-scoped. Support can read transition history and
reconciliation differences. Card top-up accepts only synthetic references and
uses an idempotency key. Admin verification requires the verification flag.
Promotion edits require the complete period and active flag. End dates are
exclusive. A conflict response preserves the prior period.

run npm ci --prefix tools/openapi-validation, then npm run --prefix
tools/openapi-validation validate. The Compose smoke script
scripts/ci/unified_payment_smoke.py exercises all three providers with actual
HTTP registration, login, card funding and replay against a disposable stack.
