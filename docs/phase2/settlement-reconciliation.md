# Settlement and reconciliation foundation

This document describes the settlement/reconciliation implementation on
`feature/settlement-reconciliation`. It is a provider-neutral evidence foundation, not a
settlement-format parser, financial posting workflow, or Payment outcome processor.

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
   supplied supported reference disagrees, then `CURRENCY_MISMATCH`, then `AMOUNT_MISMATCH`;
   otherwise report `EXACT_MATCH`.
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

This branch does not apply provider outcomes or implement callback-driven Payment transitions.
PR2's callback receipt boundary records normalized receipts and deduplicates/conflict-checks them,
but does not authenticate callback origin or classify raw callback data as trusted Payment
evidence. `ProviderEvidence` and `OutcomeEvidence` enforce DTO shape only; their constructors do not
authenticate a provider or prove that evidence is authoritative. The
`PaymentUseCases.applyOutcome(OutcomeEvidence)` contract exists, but no production class implements
or wires it on this branch. `PaymentApplication.applyOutcome` is only a nonregistered in-memory
harness method and throws `UnsupportedOperationException`.

The safe contract shape is `BillerAdapter.BillerResult` from a provider adapter into trusted
composition, followed by Payment-owned `PaymentUseCases.OutcomeEvidence` and the Payment outcome
application boundary. Composition must bind the result to the original Payment/provider
correlation, validate provider-owned evidence, and call Payment outside provider I/O; Payment owns
state transitions and Wallet coordination. For callbacks, PR2 currently exposes only
`BillerCallbackPort.record(CallbackPayload)`. It records receipts and does not provide verified
callback evidence or an authorized Payment outcome call. A normalized callback receipt cannot be
promoted to `OutcomeEvidence` based on structural checks alone.

PR #49 is open and unmerged, based on `develop`, not this PR2-based branch. Its current head
contains a production `PaymentDispatcher`, `PaymentOutcomeProcessor`, `PaymentLifecycleService`,
and `PaymentRecoveryWorker`. The dispatcher checks adapter-result correlation before creating
`OutcomeEvidence`; the recovery worker selects persisted recovery attempts, checks inquiry
correlation, and performs provider status I/O outside a database transaction. Payment outcome
processing is transactional and uses Payment and Wallet owner ports. The public
`PaymentUseCases.applyOutcome` interface is not implemented by a public PR3-compatible adapter
there; the lifecycle path uses those branch-local Spring services. These files are teammate-owned
and are not copied into PR3.

PR #49 does not establish a cryptographic callback-verification contract for PR2 receipts.
Provider-evidence DTO validation remains structural. PR3 therefore does not route callback
receipts or import PR #49's unmerged services.

`BillerAdapter.inquireStatus(ProviderCorrelation)` exists, but this branch has no production
unresolved-payment query, recovery coordinator, or wired Payment-owned outcome application. No
inquiry result is allowed to change Payment state here. The exact dependency is an integrated,
production Payment-owned outcome service plus an approved provider-evidence verification contract
and composition path for each source (submission, inquiry, or callback). Until those are available,
do not apply transitions, invent verification semantics, or infer final failure from settlement
absence.

## Outstanding decisions and deferred work

- **Migration coordination:** this branch uses V12 for callback receipts (PR #48 dependency) and
  V13 for settlement/reconciliation. Open PR #43 currently proposes different V12 account
  verification and V13 login-lockout migrations. Those version numbers collide if both branches
  are integrated. Per D08, the migration owner must coordinate new versions and merge order before
  either conflicting migration set is merged; this branch does not rewrite V13. PR #50's current
  V16 migration does not collide with this branch's V12/V13 files.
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
- **Payment/recovery dependency:** PR #48 remains the callback-receipt dependency of this stacked
  PR. PR #49 remains an independent, open Payment lifecycle/recovery implementation. Integrating
  outcome application here requires the Payment owner's public application contract and the
  Integration owner's approved, source-specific evidence-verification contract. Reconciliation
  must not bypass either boundary.
- Provider-specific parsers, a public REST API, callback authentication/freshness/replay policy,
  inquiry retry schedules, automated discrepancy resolution, Wallet accounting, refunds and
  ElectroCo V2 are intentionally deferred.

See [team decisions](team-decisions.md), [instructor clarifications](instructor-clarifications.md),
and [module contracts](module-contracts.md) for the current authority and ownership records.
