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

The `feature/security-rest-apis` branch adds the Spring Security and REST adapter around these existing use cases. It validates the exact opaque bearer token through `AuthenticationUseCases.validate`, puts the returned persisted account identity and role in a trusted principal, and builds the request `ActorContext` from that principal. Clients cannot set the caller's identity or role. Authentication is stateless, the security context is cleared after each request, and unknown routes are denied by default. The application services continue to enforce role and ownership rules.

The public allowlist contains `POST /api/v1/auth/login`, `POST /api/v1/accounts`, health, and OpenAPI documentation. All other API routes require bearer authentication and explicit role rules. Login returns the raw token only after success; protected and sensitive responses use no-store caching. Invalid credentials use a generic 401 response. Logout revokes only the presented session. CORS permits configured explicit origins, does not allow credentials, and accepts only the documented methods and headers. Only health is exposed under Actuator, without health details. Spring Boot's generated in-memory user configuration is excluded, so startup creates no default password or alternate default-user login.

Implemented REST roles are: Customer/Agent/Support/Admin for logout and self-profile; Customer/Agent for own-wallet balance and movement history; Agent for D47 cash transfers to Customer accounts; Support/Admin for safe account lookup; Support for manual block creation, history, and lifting. No controller is added for password reset, privileged-account provisioning, account verification mutation, card funding, payment search, or internal ledger posting.

E02 privileged demo provisioning and E05 password reset remain unspecified and are not implemented. E06's proposed five-failure/15-minute lockout is not enabled pending confirmation of the policy and recovery behavior. E03/E04 defaults are implemented but remain pending instructor confirmation. Authentication does not implement logout-all or credential-change invalidation because no credential-change lifecycle exists yet.

V1 already owns `login_sessions`; V10 adds `last_activity_at`, initializes existing rows from `created_at`, and indexes active account activity. It preserves the original session table and requires the Accounts branch's migrations V7–V9 as its base.
