# Unified API integration

Develop at 20557d0 includes wallet transaction boundaries, holds, idempotency,
admission and notifications. The combined branch integrates verification (#43),
owner lookup (#44), card funding (#46), callback storage (#48), lifecycle (#49),
Catalog and Fees (#50), settlement (#52), authentication and REST (#53) and
provider mocks (#54). Deployment #51 is independent.

### Schema upgrade

Deploy one combined artifact from V1. The production migration history now ends
at V19: verification and lockout use V12/V13, card recovery V14, callback
receipts V15, Catalog V16, settlement V17, runtime limits V18, and durable work
delivery/outbox V19.
DatabaseSchemaIT tests fresh installation, restart, checksum validation and an
upgrade retaining an existing payer. Keep old branch databases isolated for a
reviewed migration. No automatic production history repair is provided.

### Financial behavior

The provider is called after dispatch commits. The payment lock always precedes
the receipt insert, history and wallet effects. The callback validates the original
quote and evidence locally while holding that lock. A matched receipt is checked
against the actual payment outcome on every authenticated redelivery. Conflicting
evidence is audited, and an exception rolls back both receipt and outcome.
The recovery worker uses the same locked processor, stable correlation and hold.
PaymentRestJourneyIT covers successful and failed callbacks, rollback, redelivery,
cross-provider evidence, a concurrent status result and suppression. The Compose
smoke checks actual callback delivery over the internal network.

### Verification entry points

- Full Maven verification includes unit, architecture, PostgreSQL, mocked HTTP,
  callback race and synthetic V2 protocol tests. The local Postman fixture is opt-in.
- `python scripts/ci/provider_test_runner.py` discovers the four Python mock suites.
- `npm run --prefix tools/openapi-validation validate` checks the published specification.
- Use the README Compose procedure and run `python scripts/ci/unified_payment_smoke.py`
  against a disposable stack. It creates a customer, funds through the card mock,
  pays all three billers, repeats requests, polls completion and checks exact balances.
- For failed payments, unsigned callbacks, suppressed delivery, rollback and
  recovery use PaymentRestJourneyIT, PaymentLifecycleIT and ProviderMocksIT.
- Enable the additional docker-compose.electroco-v2.yml overlay and give it an
  independent secret for the ElectroCo change request. ElectroCoV2IT verifies
  that the real Python endpoint rejects the wrong key and processes inquiry,
  payment and status. D37 concerns outbound requests only.

### Review and policy

The combined branch is the dependency-resolution candidate for develop. Review
each feature's scope and the combined diff including migrations before approval.
Avoid deploying intermediate feature heads. Retain existing PR history and
coordinate disposition of the stacked branches after the integrated merge.
Production providers need external contracts. TA confirmation of settlement
absence and authoritative revisions is outstanding. Support can read reported
differences, while settlement import and scheduling use existing internal ports.
