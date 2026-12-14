# Authentication and session implementation

## Adopted technical defaults

- Login uses the normalized phone number already selected by D14. Accounts applies the same libphonenumber E.164 normalization used by registration, with Egypt as the default region.
- Authentication calls an Accounts-owned verification boundary. The Accounts adapter looks up the account and its existing credential and invokes the existing Argon2id `CredentialService`; Authentication never reads the credential table or handles a password hash.
- Unknown phone, account without credentials, malformed phone and incorrect password have the same public failure message. No phone/password values are logged or written to audit.
- Successful login creates a 256-bit URL-safe opaque token using `SecureRandom`. The raw token is returned once in the internal login result. Only its SHA-256 digest is stored; the token has no identity or role claims.
- Session lifetime is eight hours absolute and 30 minutes idle, both configurable under `paylink.auth.session`. Each successful validation refreshes `last_activity_at`; reaching either boundary rejects the token. These are implementation defaults for proposed E03, not instructor-approved policy.
- Multiple independent concurrent sessions are allowed. Logout revokes only the presented token. Repeated logout succeeds as a no-op. Proposed E04 is not instructor-confirmed.
- Every validation resolves the account and current role from Accounts. Client-provided identity/role is not an input to this contract. Accounts has no disabled/suspended state. Payment admission blocks remain governed by D27 and do not themselves disable login.
- Login and logout success are transactionally audited by session ID. Credentials, raw tokens and phone numbers are excluded. Audit failure rolls back session creation/revocation.

## Scope and open items

This milestone supplies application use cases and database-backed persistence, not HTTP controllers or a Spring Security request filter. REST composition must translate a validated bearer token to a request-scoped trusted `ActorContext` and reject client identity fields.

E02 privileged demo provisioning and E05 password reset remain unspecified and are not implemented. E06's proposed five-failure/15-minute lockout is not enabled pending confirmation of the policy and recovery behavior. E03/E04 defaults are implemented but remain pending instructor confirmation. Authentication does not implement logout-all or credential-change invalidation because no credential-change lifecycle exists yet.

V1 already owns `login_sessions`; V10 adds `last_activity_at`, initializes existing rows from `created_at`, and indexes active account activity. It preserves the original session table and requires the Accounts branch's migrations V7–V9 as its base.
