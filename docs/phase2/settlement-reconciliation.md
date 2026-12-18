# Settlement and reconciliation foundation

This document records the settlement/reconciliation implementation originally prepared on
`feature/settlement-reconciliation`. It is a provider-neutral evidence foundation, not a
settlement-format parser, financial posting workflow, or Payment outcome processor. The final
integrated status is tracked in [the completion report](../release-readiness/PayLink-Final-Completion-Report.md)
and the report-only authority boundary remains governed by E13/E14 below.

## Settlement evidence

`SettlementPort.importFile(ImportCommand, ActorContext)` accepts original non-empty bytes and
caller-normalized records. It does not interpret a provider-specific file format. Each record must
have a positive exactly storable amount, ISO currency, positive row number, and at least one of a
PayLink payment reference, provider correlation, or provider transaction reference. A record and
the original byte array are defensively copied at the API boundary.

File identity is the tuple `(providerCode, sourceSystem, sourceIdentity)`. The caller supplies
`sourceIdentity`; it is treated as an opaque token, not parsed as a provider version or filename.
The current fail-closed technical convention is:

- The same identity and same fingerprint returns the original file ID as `DUPLICATE`.
- The same identity and different fingerprint appends a conflict containing the attempted bytes
  and returns `CONFLICT`; accepted evidence is never overwritten.
- A new identity stores the original bytes, their SHA-256 hash, a fingerprint of identity/bytes/
  normalized records, and the ordered normalized records.
- A new file and its audit fact commit atomically. Duplicate deliveries cause no second import;
  conflicting deliveries preserve both the accepted evidence and attempted content.

Accepted imports, identical duplicate deliveries and conflicting deliveries each append an audit
fact in the caller's transaction. Duplicate attempts do not create a second file or record set.

This is a technical convention, not a settled file revision policy. E14 remains proposed: the
team must approve how provider versions/revisions map to source identity, and whether a provider
may correct a file under a prior identity. The recommended contract is immutable file identity:
an identical delivery is a duplicate, changed content is a conflict, and a legitimate revision
uses a distinct source identity or a separately approved explicit revision contract. This schema
does not infer revision lineage between distinct identities. Until that relation is approved,
changed content under the same identity remains a conflict, never a replacement.

## Reconciliation contract and matching

`ReconciliationPort.reconcile(ReconciliationCommand, ActorContext)` requires an explicit provider,
unique run key, half-open admission-time window `[fromInclusive, toExclusive)`, selected settlement
file IDs and selected Payment states. No file discovery, business-date interpretation, state
selection, or schedule is inferred by the service.

Reconciliation reads settlement evidence through `SettlementEvidencePort` and obtains Payment
snapshots through the Payment-owned, read-only `PaymentReconciliationPort`. It compares provider
correlation and PayLink payment reference only. Provider transaction references are retained as
evidence but are not used to match because no authoritative Payment-side transaction-reference
contract exists.

The deterministic rules are:

1. If supplied PayLink reference and provider correlation identify different selected payments,
   report `CONFLICTING_EVIDENCE`.
2. If neither supported reference identifies a selected payment, report
   `UNMATCHED_SETTLEMENT`.
3. If another record already represents that payment, report `DUPLICATE_SETTLEMENT` when all
   compared evidence fields match, otherwise `CONFLICTING_EVIDENCE`.
4. For a first record mapped to a payment, report `PROVIDER_REFERENCE_MISMATCH` when either
   supplied supported reference disagrees; when the references agree but the Payment is `FAILED`,
   report `CONFLICTING_EVIDENCE` (the settlement lists a payment PayLink considers failed); then
   report `CURRENCY_MISMATCH`, then `AMOUNT_MISMATCH`; otherwise report `EXACT_MATCH`.
5. Report `MISSING_SETTLEMENT` for a selected Payment not represented by any settlement record.
   “Missing” means absent from the specific files and selected Payment snapshot only. It is not
   proof of provider failure or authoritative settlement absence.

Amounts are compared exactly as `BigDecimal`; currency is compared exactly. There is no tolerance,
rounding, conversion, or automatic discrepancy resolution. If conflicting references point at
different payments, the evidence is marked conflicting and both payments are considered
represented for that run; the matcher does not manufacture extra “missing” findings.

The same `(providerCode, runKey)` and same input/snapshot fingerprint returns the stored report as
`DUPLICATE`. Reusing that key for a changed snapshot appends a run-conflict record and returns
`CONFLICT`; it does not replace the original report. A newly created report, its findings,
monotonic file processing-status updates, and audit fact commit in one local database transaction.
Unique constraints and append-only database triggers protect source evidence and reports.
Reconciliation performs no provider HTTP call and writes no Payment, Wallet, or ledger state.

### Evidence conclusions and finality

- **Positive evidence** is a normalized settlement record preserved with its original file bytes.
  The matcher can report exact matches, reference/amount/currency discrepancies, duplicate records,
  or conflicting evidence. A reported match is a comparison result, not an assertion that the
  provider's file is complete or that its contents are independently authenticated.
- **Missing evidence** means only that no matching record appeared in the explicitly selected
  files for the explicitly selected Payment snapshot and window. It produces `MISSING_SETTLEMENT`;
  it does not prove that the provider did not process or settle the payment.
- **Contradictory evidence** includes conflicting file content under one identity, two supported
  references identifying different Payments, inconsistent duplicate records, or evidence that
  disagrees with the matched Payment's references, amount, or currency. These conditions remain
  findings for review; they do not choose which source is authoritative.
- **Permitted conclusions** are the persisted comparison findings, their source references, and
  their audit trail. **Prohibited actions** include changing Payment state, releasing/capturing
  funds, posting Wallet/ledger entries, or automatically resolving a discrepancy.

The requirements document describes a definitive result file as a way to resolve an `UNKNOWN`
Payment, but this project has not defined provider completeness, authentication, or an evidence
authority contract for settlement files. D36 permits only definitive evidence to resolve `UNKNOWN`;
E13 remains blocked until that evidence contract and treatment of absence are approved. This
implementation therefore remains reporting-only.

## Payment outcomes and inquiry recovery

The current integrated candidate wires `PaymentLifecycleService`, `PaymentDispatcher`,
`PaymentOutcomeProcessor`, `PaymentRecoveryWorker` and the Payment-owned
`PaymentUseCases.applyOutcome` path. Provider submission and status inquiry execute outside a
database transaction. Payment binds each result to its stored quote, provider, correlation and
subscriber operation before applying the typed outcome through Payment and Wallet owner ports.
Retries and unresolved outcomes preserve held funds until a definitive provider result is
available.

The TopUpNet callback path is also wired for the mock profile: the request authenticator checks a
timestamped HMAC fixture, callback identity and request binding; Payment locks the matched payment,
stores/deduplicates the receipt and applies the bound outcome in its transaction. Duplicate or
conflicting deliveries do not produce a second financial effect. This is a PayLink mock protocol,
not external provider approval. V2 provider signing and real-provider callback evidence remain
subject to the Integration contract decisions; structurally valid data alone is not authority.

Settlement reconciliation remains a separate, read-only reporting boundary. It may compare its
selected evidence with Payment snapshots, but it must not substitute a file row or missing row for
the authenticated source-specific evidence contract above. In particular, no reconciliation
finding changes Payment, releases/captures funds, or posts Wallet/ledger state.

## Outstanding decisions and deferred work

- **Migration coordination:** the current integration candidate resolves the earlier version
  collisions and has a sequential V1–V18 migration history. Fresh-database and upgrade-path
  PostgreSQL tests pass. Future migrations must continue from V18 and remain append-only.
- **E13 (blocked):** positive rows may produce comparison findings; missing rows produce only
  `MISSING_SETTLEMENT`; contradictory sources produce conflict/mismatch findings. None is currently
  approved as sufficient to transition Payment or mutate Wallet. The Student Brief permits a
  definitive result file to resolve `UNKNOWN`, but the authoritative source/completeness and
  verification contract remains unspecified. Recommendation: preserve this reporting-only rule
  until the owner approves what makes settlement evidence definitive and whether a complete
  provider window can prove absence.
- **E14 (proposed):** the recommended policy is immutable source identity: identical fingerprint is
  a duplicate; different content under that identity is an appended conflict; a revision must use
  a distinct identity or a separately approved explicit revision contract. The schema preserves
  bytes and does not overwrite; it does not currently link distinct identities as revisions.
  Approval is still needed for provider-neutral revision identity and lineage.
- **D35 (accepted; only safe scheduling infrastructure implemented):** the opt-in scheduler fires
  daily at 02:00 `Africa/Cairo` and delegates to `ScheduledReconciliationUseCase`. It is disabled
  unless `paylink.reconciliation.schedule.enabled=true`. No production use-case implementation is
  registered, so enabling it now fails application startup rather than running an unscoped job.
  Activation requires approved file discovery, report-window semantics, selected Payment states,
  deterministic per-provider/day run keys, and durable/audited failure handling. The existing
  `(providerCode, runKey)` database uniqueness provides duplicate/concurrent same-key protection
  only when the future use case uses a deterministic key.
- **D35 manual trigger (not implemented):** `ReconciliationPort.reconcile(command, actor)` is an
  internal application use case that validates scope and records execution audit facts, but
  `ActorContext` is not authentication/authorization. No approved role/permission for manual
  execution, public REST security filter/controller, or endpoint contract exists in this branch.
  A manual endpoint must wait for those decisions; no role or route is inferred.
- **Provider approval:** the installed TopUpNet callback authentication is test-only and the
  Historical snapshot: ElectroCo V2 was then in PR #55. The two unique commits are now in PR #56
  and remain mock-only; production contract, key/freshness/replay policy and external credentials
  still require approval. See the current [V2 boundary](electroco-v2-boundary.md).
- **D35 manual trigger:** no authenticated manual-reconciliation REST permission or endpoint is
  approved. Do not infer one from internal `ActorContext`.
- Refunds and daily Admin totals are optional FR-27/FR-28 scope and were not part of this readiness
  correction.

See [team decisions](team-decisions.md), [instructor clarifications](instructor-clarifications.md),
and [module contracts](module-contracts.md) for the current authority and ownership records.
