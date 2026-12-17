# Asynchronous payment recovery

Only a request-bound, adapter-validated PENDING submission means acceptance.
The dispatcher treats missing evidence or mismatched correlation as uncertain.
Payment keeps the original SENT_TO_BILLER claim, correlation and hold. Under its row
lock it appends PAYMENT_PROVIDER_ACCEPTED with the evidence reference and a stable
fact ID derived from payment ID, and inserts all three attempts in the same commit.
Attempt one on a sent payment is the durable acceptance marker. Both the stale
candidate query and the locked recheck exclude it, even after exhaustion. Keep
these rows for the lifetime of the payment. Repeated evidence cannot re-anchor them.

For UNKNOWN the anchor is the transition time. For acceptance it is observation
time plus PAYLINK_PAYMENT_ASYNC_ACCEPTANCE_WAIT (positive, default PT1M).
D28 offsets from either anchor are +1, +5 and +15 minutes, so defaults yield
+2, +6 and +16 minutes after acceptance. Enable the existing worker with
PAYLINK_PAYMENT_RECOVERY_ENABLED=true. A PENDING status is inconclusive for
both states. An expired claim consumes one slot. Never resubmit or release
on exhaustion. Late authoritative results still go through the locked outcome
processor and cannot rewrite a finished attempt. Final conflicts require review.
