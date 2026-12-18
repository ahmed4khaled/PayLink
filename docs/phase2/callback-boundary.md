# Provider evidence boundary

Submission PENDING requires validation against the original operation, provider
correlation and evidence. Absence or contradiction means UNCERTAIN. Status PENDING
never settles or upgrades a payment. Only definitive evidence can settle it.

CallbackPayload validates structure. Receipt storage enforces a unique provider
and event pair (provider and correlation for legacy payloads without event IDs).
The length-framed fingerprint compares normalized fields, including evidence,
independently of the transport timestamp. Keep receipts for the project lifetime.
Neither a fingerprint nor a successful insert authenticates a sender. Legacy
ElectroCo input is receipt-only. Authenticated ingress must verify first and
join receipt recording and Payment outcome application in the same transaction.
Never use a duplicate receipt alone to suppress a previously unapplied outcome.

V15 reserves callback storage after verification V12/V13 and card V14.
This replaces only the unmerged branch's V12 allocation. Deploy the combined
set in order from develop V11. Isolate any experimental database already on
the old branch numbering for explicit operator migration, never repair history
or erase data automatically.
