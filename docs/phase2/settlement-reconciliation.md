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

PR #49 is open and unmerged, based on `develop`, not this PR2-based branch. It contains a separate
Payment dispatcher, outcome processor and recovery worker. The dispatcher checks adapter-result
correlation before creating `OutcomeEvidence`; the recovery worker checks inquiry correlation and
performs provider status I/O outside a database transaction. Its processor is internal to that
branch and does not establish a cryptographic callback-verification contract for PR2 receipts.
PR3 does not copy or depend on those unmerged implementations.

`BillerAdapter.inquireStatus(ProviderCorrelation)` exists, but this branch has no production
unresolved-payment query, recovery coordinator, or wired Payment-owned outcome application. No
inquiry result is allowed to change Payment state here. The exact dependency is an integrated,
production Payment-owned outcome service plus an approved provider-evidence verification contract
and composition path for each source (submission, inquiry, or callback). Until those are available,
do not apply transitions, invent verification semantics, or infer final failure from settlement
absence.

## Outstanding decisions and deferred work

- **E13 (blocked):** alternatives are (a) require a positive definitive provider record and treat
  absence only as a discrepancy, or (b) treat absence as evidence only for a provider-declared,
  complete settlement window with an approved finality rule. The safe recommendation is (a) until
  the provider contract and authoritative window-completeness evidence are approved. This leaves
  `UNKNOWN` unresolved by absence and keeps Payment transitions outside this module.
- **E14 (proposed):** alternatives are (a) immutable source identity with every correction/revision
  assigned a distinct identity, or (b) a provider-defined stable file ID plus explicit revision
  number. Replacing evidence under an unchanged identity is not safe. Until the team approves a
  provider-neutral identity/version contract, this implementation fails closed: identical
  fingerprint is a duplicate; changed content under the same identity is a preserved conflict.
  Revision reprocessing remains undecided.
- **D35 (accepted, not implemented here):** the agreed target is daily reconciliation at
  configurable 02:00 `Africa/Cairo` plus an authorized manual trigger. A scheduled worker needs
  approved file discovery, a report window and selected Payment states; an authorized manual route
  additionally needs a public trigger/auth contract. The recommended sequence is to keep the
  existing explicit `ReconciliationCommand` as the internal boundary, define those inputs and
  authorization, then add a scheduler/route wrapper. No trigger or schedule is inferred in this
  branch.
- Provider-specific parsers, a public REST API, callback authentication/freshness/replay policy,
  inquiry retry schedules, automated discrepancy resolution, Wallet accounting, refunds and
  ElectroCo V2 are intentionally deferred.

See [team decisions](team-decisions.md), [instructor clarifications](instructor-clarifications.md),
and [module contracts](module-contracts.md) for the current authority and ownership records.
