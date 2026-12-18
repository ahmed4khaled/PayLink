> Integration update, 18 December. Admin promotion writes and Catalog discovery are enabled in the unified stack. See [team decisions](team-decisions.md) for the approved overlap rule. The following records the earlier #50 baseline.

# Catalog and Fees Management implementation evidence

Branch: `feature/catalog-fees-management`
Baseline: `origin/develop` at `99e4a2c5025ae175bc585729c48ec175790c5e1c`
Status: This document records the #50 feature-branch baseline. In the integrated 18 December candidate, authenticated Catalog/Fees administration and promotion writes are enabled. Runtime Admin payment-limit management is implemented through the Fraud-owned `LimitConfigurationPort`, a typed V18 row, and Admin-only REST routes. The final report records PostgreSQL and assembled admission verification.

## Requirements checked

The repository's `docs/requirements.md` lists FR-6 (admin adds, edits and disables billers/services) as **Must**, FR-7 (customer views billers and required fields) as **Must**, FR-24 (admin edits fees and limits without redeployment) as **Should**, and FR-25 (audit money movements and admin actions) as **Must**. US-007 AC 1–6 covers biller CRUD/deactivation, service changes, preventing disabled billers from new payments, and auditing. US-008 AC 1–6 covers active biller and service discovery, required/mandatory fields, input validation, and excluding disabled billers. US-025 AC 1 and 3–10 covers fee updates, runtime effect, audit identity/time/object/history, and denying unauthorized changes; AC 2 is the separate limit configuration responsibility. HC-08 requires that a new biller needs only a new integration and configuration.

`docs/requirements.pdf` is present and was inspected; it is a requirements-pack PDF, not the original Student Brief. The original Student Brief is not available in this checkout, consistent with the limitation recorded in the existing traceability document. FR/US wording and priorities above therefore cite the checked-in requirements pack, not a fresh inspection of the original brief.

E11 (Ahmed-approved 11 December 2026) approves quote-time selection: active base rule plus matching active biller promotion; start inclusive, end exclusive; each qualifying promotion waives the fee; overlapping qualifying rows use the lowest UUID as quote evidence. It explicitly leaves runtime configuration and write-time overlap controls open. E16 assigns biller/fee policy ownership to Basmala. The approved commission policy remains 40% of service fee on eligible completion (D13); no variable commission ownership/configuration contract is recorded.

## Implemented in this worktree

### Catalog customer discovery

- `CatalogDiscoveryPort` and `CatalogDiscoveryService` return explicit read DTOs, only query active billers/services, include the existing optional amount bounds, and preserve the Catalog's established field-name ordering and validation rules.
- The proposed customer routes use `/api/v1`: `GET /api/v1/catalog/billers`, `GET /api/v1/catalog/billers/{billerId}/services`, and `GET /api/v1/catalog/services/{serviceId}`. Their target policy requires a valid bearer session and allows any authenticated role, pending team approval. The controller is conditional on the official AH-013A `RestSecurityConfiguration`; because that boundary is absent from this branch, the HTTP routes are currently unavailable. Unknown service IDs map to 404 when activated. DTOs do not expose persistence entities or provider routing codes.
- Existing service selection through `CatalogPort.getService` continues to reject inactive services and services owned by inactive billers.

### Catalog administration

- `CatalogAdminPort` and `CatalogAdminService` support biller create/update/activate/deactivate and service create/update/activate/deactivate, including replacing subscriber-field definitions.
- Updates preserve biller/service IDs and references. Deactivation is used in place of deletion. Changes and input-field replacement share the caller transaction with `AuditPort.append`; the existing audit implementation rolls back required writes when audit persistence fails.
- Biller and service rows carry optimistic `version` values added by V16. Administration uses optimistic force-increment on updates and service-schema replacement, so stale concurrent changes fail and the child input-field replacement rolls back with the parent conflict. V16 is Basmala-proposed; the V12–V15 allocation and integration order require coordination with the other migration owners.
- A service may have an empty subscriber schema. Duplicate, malformed, over-limit and unsupported definitions remain rejected. Existing service reassignment to a different biller is rejected before mutation.
- The module service rejects non-Admin actor contexts and invalid service definitions. These are trusted module calls, not REST authentication: `ActorContext` explicitly says constructing its DTO does not authenticate a caller.
- **No Catalog or administrator HTTP routes are active in this branch.** The discovery controller is gated on the official `RestSecurityConfiguration`. The AH-013A implementation remains uncommitted in the separate `D:/Projects/PayLink-rest-api` worktree on `feature/rest-api`; it is not part of this branch or its build. Integrate and review that authenticated boundary before activating discovery or adding Catalog/Fees admin routes. Admin routes must derive `ActorContext` from its validated principal, enforce `ADMIN`, and map validation, stale-version and conflict errors. This PR does not add a second authentication system.

### Runtime base fee rules

- `FeeConfigurationPort` and `FeeConfigurationService` support the existing fixed, percentage-with-minimum, and tiered rules. They use `FeeRule` domain validation, BigDecimal/EGP precision, the existing tables, and an Admin actor context.
- A change deactivates and retains the previous rule, then creates a new rule ID. Accepted quote amounts and `fee-rule:<id>` evidence remain stable; subsequent quotes resolve the new active ID. Each change supplies the active rule ID the administrator last read (empty for first configuration). A PostgreSQL transaction advisory lock serializes changes per service, then the service compares that expected ID with the current active rule. A stale administrator receives a conflict; the existing unique active-rule-per-service index remains the final invariant, including first-time configuration.
- Every accepted change appends an Audit fact in the same transaction. No migration was needed. Existing commission calculation stays at the approved fixed 40%; commission posting remains Wallet-owned.
- **Promotion writes and configuration routes remain unimplemented.** E11 approves quote-time selection and evidence, but leaves runtime configuration and write-time overlap controls open. No overlap rule is invented here. Quote-time behavior remains unchanged.
- Limit configuration remains outside this module and outside this PR slice; the existing module contract assigns limit ownership separately.

## TDD and test evidence

Earlier feature tests recorded real missing-type/method compile failures. The additional concurrency/schema/audit cases in this continuation were added against the approved implementation choices; no historical RED run is claimed for them. A first PostgreSQL run exposed a remaining empty-schema guard in `CatalogService`; that guard was removed, and the repeat focused suite passed.

| Slice | Focused Green evidence |
|---|---|
| Catalog discovery | `CatalogDiscoveryTests` covers active filtering, non-empty and empty schemas, ordering and inactive service behavior. `CatalogCustomerControllerTests` checks DTO/status mappings in standalone MVC tests; `PaylinkApplicationTests` verifies Catalog HTTP routes remain unpublished without AH-013A security. |
| Catalog admin module contract | `CatalogAdminServiceTests` covers audited create, non-Admin rejection, stable service identity, reassignment rejection, empty schemas and invalid field definitions. |
| Runtime base fees | `FeeConfigurationServiceTests`, `FeePricingServiceTests`, `FeeRuleTests`: 27 tests passed, 0 failures/errors/skips. |
| Catalog concurrency | `CatalogConcurrencyIT`: 3 PostgreSQL tests passed for competing biller changes, service changes and input-schema replacements; stale writes are rejected and do not add audit rows. |
| Audit rollback | `CatalogFeesAuditAtomicityIT`: 2 PostgreSQL tests passed; injected audit failures roll back Catalog mutations/schema changes and fee-rule replacement. |
| Persistence and fee concurrency | `CatalogPersistenceIT`: 2 tests passed. `FeePricingPersistenceIT`: 13 tests passed, including historical quote evidence, concurrent replacements and concurrent first-time configuration. |

The final full `clean verify` and OpenAPI validation for this continuation are recorded in the final review. PostgreSQL 17/Testcontainers ran the persistence tests. V16 adds optimistic version columns; no earlier migration was edited. The local runtime branch intentionally contains V1–V11 and V16 only; V12–V15 are not filled with placeholders. The current proposal assigns V12/V13 to Account Verification/Failed Login Lockout (#43), V14 to Card Funding Recovery (#46), V15 to Callback Receipts (#48), and V16 to Catalog. Fetched refs show #43's V12/V13, #46's V14, and #48 still has a V12 file. Migration owners must coordinate and update their branches before integration; this feature's V16 assignment is Basmala-approved but not a team-wide merge-order approval. The local persistent `paylink-db` had no application tables or Flyway history; prior test migrations used disposable Testcontainers.

## Remaining requirements and dependencies

- US-007/US-025 HTTP authorization needs the authenticated web boundary described above; the module commands alone do not complete the REST requirement. AH-013A is the concrete integration dependency, but is not yet part of this branch.
- Promotion create/update/deactivate remains deferred while E11 leaves write-time overlap controls unresolved.
- Dynamic commission-rate changes are not implemented because no approved owner/write contract exists; the accepted 40% calculation is unchanged.
- Limit administration remains assigned outside Catalog/Fees under E16.

## Basmala implementation approvals in this request

These approvals are recorded separately from team policy decisions and instructor clarifications:

- **BA-D01:** Preserve immutable fee-rule/tier history; replace rules using new IDs and preserve quote evidence. Implemented and tested.
- **BA-D02:** Use optimistic locking for biller/service edits and schema replacement. Implemented with V16 versions and PostgreSQL concurrency tests. The V16 allocation is Basmala-proposed and awaits migration-owner coordination before integration.
- **BA-D03:** Protect replacements and first-time fee configuration. Implemented with per-service PostgreSQL transaction advisory locking, expected-active-rule comparison and the existing unique index; both races are tested.
- **BA-D04:** Reject service reassignment. Implemented and unit-tested.
- **BA-D05:** Permit empty subscriber schemas while validating malformed and duplicate definitions. Implemented across API, service and persistence tests.
- **BA-D06:** Preserve D13's fixed 40% commission and Wallet ownership. No variable commission configuration was added.
- **BA-D07:** Preserve E11 quotation behavior; no promotion writes or new overlap policy were added.
- **BA-D08:** Do not implement limits; E16 assigns ownership separately.
- **BA-D09:** Do not expose admin HTTP routes until the existing authenticated web boundary is integrated into this branch. No parallel authentication was introduced.
- **BA-D10:** Keep Audit append inside the Catalog/Fees mutation transaction. PostgreSQL rollback tests pass for both modules.

These approvals do not change shared team decisions or instructor status. They do not resolve E11 or approve a new public HTTP contract.
