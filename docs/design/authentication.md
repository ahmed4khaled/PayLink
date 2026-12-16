# Authentication and session implementation

## Adopted technical defaults

- Login uses the normalized phone number already selected by D14. Accounts applies the same libphonenumber E.164 normalization used by registration, with Egypt as the default region.
- Authentication calls an Accounts-owned credential boundary. The adapter checks the existing Argon2id `CredentialService` and returns only the account ID and match result to Authentication; it never exposes a password hash. Malformed and unknown phone values perform a dummy Argon2id match.
- Unknown phone, account without credentials, malformed phone, incorrect password and active lockout return the same authentication failure message. Phone numbers and passwords are never logged or audited. When E06 is explicitly enabled, known-account failure and lockout events are audited with a system actor and account reference.
- Successful login creates a 256-bit URL-safe opaque token using `SecureRandom`. The raw token is returned once in the internal login result. Only its SHA-256 digest is stored; the token has no identity or role claims.
- Session lifetime is eight hours absolute and 30 minutes idle, both configurable under `paylink.auth.session`. Each successful validation refreshes `last_activity_at`; reaching either boundary rejects the token. These E03 defaults are implemented; instructor confirmation remains pending.
- Multiple independent concurrent sessions are allowed. Logout revokes only the presented token. Repeated logout succeeds as a no-op. E04 implementation is complete; instructor confirmation remains pending.
- Every validation resolves the account and current role from Accounts. Client-provided identity/role is not an input to this contract. Accounts has no disabled/suspended state. Payment admission blocks remain governed by D27 and do not themselves disable login.
- Login and logout success are transactionally audited by session ID. Credentials, raw tokens and phone numbers are excluded. Audit failure rolls back session creation/revocation.
- E06's member-accepted proposal is five consecutive failures then a configurable 15-minute lockout. `login_failures` serializes state changes under the Accounts row lock. The failed-attempt threshold and lock duration are configurable; success clears the counter, expired lockout starts a fresh counter, and failures during an active lock do not extend it. The feature defaults off (`paylink.auth.lockout.enabled=false`) until instructor confirmation.
- Verification writes use the persisted Admin role, reject self-verification, lock the target account, and atomically update the verification level, evidence event, and audit. Same-evidence retries return the existing event without duplicate audit; conflicting evidence is rejected. D15/AQ-02 remains instructor-pending, so `paylink.accounts.verification.admin-approval-enabled` defaults false.
- E02 provisioning creates only configured Admin and Support accounts, hashes passwords with Argon2id, audits new accounts, and does not overwrite an existing account. It exists only in the `demo` profile, is excluded from `prod`, and also requires explicit enablement. Phone/name/password values come from `PAYLINK_DEMO_*` environment-backed properties; none have committed credential values.

## Scope and open items

This repository has no `SecurityFilterChain`, bearer request filter, or authentication/verification REST controller. The application APIs are internal; constructing `ActorContext` does not authenticate the caller. General HTTP authentication, role/ownership enforcement, and 401/403 mapping stay outside PR #43.

E05 password reset remains deferred. There is no approved identity-proof and delivery contract; phone-only recovery is not implemented. Logout-all and credential-change invalidation also remain out of scope because no credential-change lifecycle exists.

V1 owns `login_sessions`; V10 adds `last_activity_at`; V11 adds Notifications-owned delivery persistence; V12 adds one immutable account-verification event per account; V13 adds account-scoped failed-login state. Existing V1–V11 migrations are unchanged.
