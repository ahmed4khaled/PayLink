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
may correct a file under a prior identity. Until then, a changed delivery under the same identity
is a conflict, not a revision.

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

## Payment outcomes and inquiry recovery

This branch does not apply provider outcomes or implement callback-driven Payment transitions.
PR2's callback receipt boundary records normalized receipts and deduplicates/conflict-checks them,
but does not authenticate callback origin or classify raw callback data as trusted Payment
evidence. The Payment `applyOutcome` API exists, but its implementation in this branch is an
unregistered in-memory harness that throws `UnsupportedOperationException`. Therefore a
callback/outcome mapper or production orchestration here would cross an unimplemented trust and
ownership boundary.

The `BillerAdapter.inquireStatus(ProviderCorrelation)` contract exists, but this branch does not
have a production unresolved-payment query, recovery coordinator, retry policy, or wired
Payment-owned outcome application. No inquiry result is allowed to change Payment state here.
Payment lifecycle/recovery work must use the Payment-owned implementation and an explicitly
validated provider-evidence boundary; do not infer authenticity, deadlines, retry counts or final
failure from settlement absence. PR #49 contains separate open Payment lifecycle work and is not
part of this branch's contents.

## Outstanding decisions and deferred work

- **E13 (blocked):** approve which settlement evidence is definitive and what, if anything, absence
  from selected evidence proves. This affects whether reconciliation may support an `UNKNOWN`
  Payment transition.
- **E14 (proposed):** approve source identity, file revision and idempotency semantics. Until then,
  changed bytes under an existing identity are preserved as conflict evidence.
- **D35 (accepted, not implemented here):** daily reconciliation is intended to run at configurable
  02:00 `Africa/Cairo` with a manual trigger. This foundation exposes only the application
  contract; scheduling, file discovery, authorization and trigger composition remain future work.
- Provider-specific parsers, a public REST API, callback authentication/freshness/replay policy,
  inquiry retry schedules, automated discrepancy resolution, Wallet accounting, refunds and
  ElectroCo V2 are intentionally deferred.

See [team decisions](team-decisions.md), [instructor clarifications](instructor-clarifications.md),
and [module contracts](module-contracts.md) for the current authority and ownership records.
