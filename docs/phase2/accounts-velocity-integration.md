# Accounts, Fraud, and Payment velocity integration

This stacked feature connects the Ahmed-approved D26/E10/D48 baseline across the existing owner modules. Payment resolves payer/key replay, locks the payer's Accounts row, and reads the authoritative active-block snapshot before recording a qualifying attempt. Fraud records the attempt and counts the persisted payer window `(attemptedAt − 60 seconds, attemptedAt]`. The sixth qualifying attempt returns the fixed ten-minute expiry request; Payment sends that request to Accounts, which persists and audits the velocity block in the caller transaction.

Accounts remains the only block writer. The internal `createVelocityBlock` operation verifies actor identity and persisted role, requires exactly ten minutes from the attempt time, and refuses creation while an existing manual/velocity block is active. Requests rejected by an active block do not record or renew a velocity attempt. Same-payer/key concurrent requests recheck the saved result under the account lock.

This branch adds no migration: V5 `payment_attempts` and V7 `account_blocks` already provide the required rows and shared block-history material. PostgreSQL regressions cover fixed expiry, non-renewal, audit rollback, concurrent sixth-attempt serialization and the admission snapshot. Unit regressions cover blocked admission, replay and same-key contention.

The TA interpretation gates and Ahmed/team review required before publishing this internal command are tracked in [team-decisions.md](team-decisions.md) and [instructor-clarifications.md](instructor-clarifications.md). The implementation uses the recorded internal baseline; it does not record TA approval.
