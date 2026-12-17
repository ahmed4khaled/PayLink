# Finalization PR 3 — Security and REST implementation

**Status:** implementation branch, based on `origin/develop` at `20557d0b3c137a5f9d06571b009a1e479e23ce7d` (17 December 2026). This document describes the branch, not merged `develop`.

## Repository and dependency state

Work is isolated in `D:\Projects\PayLink\.worktrees\security-rest-apis` on `feature/security-rest-apis`. The primary worktree and the other active worktrees were left unchanged. Latest fetched `origin/develop` is unchanged at the baseline SHA above.

| PR | State | Relevance |
|---|---|---|
| [#43](https://github.com/ahmed4khaled/PayLink/pull/43) | Open; review required; blocked pending approval | V12/V13 account verification and authentication-policy work. Verification mutation is excluded until the Accounts service and its D15 gate are available. Hosted checks passed. |
| [#45](https://github.com/ahmed4khaled/PayLink/pull/45) | Merged | Durable Wallet hold lookup; present in the base. |
| [#46](https://github.com/ahmed4khaled/PayLink/pull/46) | Open; review required; blocked pending approval | V14 CardFundingService and provider integration. Card funding HTTP is excluded until this contract is available. Hosted checks passed. |
| [#44](https://github.com/ahmed4khaled/PayLink/pull/44) | Open; review required; blocked pending approval | Payment-owned owner-scoped payment lookup. Payment HTTP remains outside this PR. Hosted checks passed. |
| #23, #31–#33, #35, #37–#39 | Merged | Registration/wallet provisioning, ledger/card/cash postings, block management, production velocity integration, authentication sessions, and Wallet transaction-boundary corrections are already represented by `develop`. |

Other active feature branches and worktrees include Payment lifecycle (#49), provider callbacks (#48), Catalog/fees (#50), deployment (#51), settlement (#52), and CI work. This branch does not merge or edit them. Payment HTTP paths remain teammate-owned integration dependencies; current payment lookup (#44) and lifecycle (#49) PRs are open.

## Spring Security behavior

- An explicit `SecurityFilterChain` uses stateless sessions, a null security-context repository, disabled form login/basic/logout/request caching, and CSRF disabled for the bearer-only API.
- The bearer filter accepts exactly one `Authorization: Bearer <43-character-url-safe-token>` value and delegates token validity, expiry, revocation, account identity, and current role to `AuthenticationUseCases.validate`.
- Spring Boot's generated in-memory `UserDetailsService` is excluded. The application does not generate/log a default password or expose an alternate default-user authentication path.
- A trusted principal carries the validated actor and presented session token. Controllers obtain `ActorContext.Authenticated` from that principal. Client identity and role headers are ignored; unknown routes and unlisted methods are denied.
- Missing, malformed, expired, or revoked credentials return sanitized 401 Problem Details with a Bearer challenge. Authenticated but disallowed roles return 403. Invalid credentials at login return a generic 401 without a bearer challenge.
- Correlation accepts one canonical non-nil UUID or generates one, rejects malformed or duplicate headers, and is present on all responses. Sensitive success and invalid-login responses are marked `no-store`.
- CORS origins are configured by `PAYLINK_CORS_ALLOWED_ORIGINS`, default to local development, reject wildcard configuration, and do not allow credentials. Actuator exposes only health and omits health details. OpenAPI documentation is public.

The 8-hour absolute and 30-minute idle session defaults and multiple-session behavior are implemented in the pre-existing Authentication service. They remain proposed E03/E04 choices pending instructor confirmation. E06 lockout stays disabled. E02 privileged-account bootstrap and E05 password reset remain unspecified.

## Role matrix

| Operation | Customer | Agent | Support | Admin | Ownership / boundary |
|---|---:|---:|---:|---:|---|
| Login and public Customer registration | Public | Public route only creates Customer | Public route only creates Customer | Public route only creates Customer | Registration service assigns CUSTOMER/BASIC and provisions its personal wallet. |
| Logout and current profile | Yes | Yes | Yes | Yes | Authenticated persisted session only. |
| Account lookup | No | No | Yes | Yes | Target ID is explicit; response omits wallet IDs, credentials, and sessions. |
| Manual block, lift, history | No | No | Yes | No | Existing Accounts service rechecks persisted Support role and writes audit facts. Only manual blocks can be lifted. |
| Wallet balance and movement history | Own wallet | Own wallet | No | No | Wallet is resolved from actor account ID; account/wallet IDs are not client parameters. |
| D47 Agent cash top-up | No | Yes | No | No | Existing Accounts service verifies persisted Agent and Customer roles; Wallet posts both sides atomically. |
| Account verification mutation / agent provisioning | No | No | No | No | Not exposed pending PR #43/D15 and the missing approved provisioning contract. |
| Card funding / Payment operations / internal ledger posting | No | No | No | No | Not exposed by this branch. CardFundingService waits on PR #46; Payment paths belong to the Payment owner. |

Application services remain authoritative for ownership and role checks. HTTP path rules add the route-level role boundary; they do not replace persisted-role checks in Accounts or Wallet.

## Implemented HTTP inventory

| Method and path | Roles | Successful response |
|---|---|---|
| `POST /api/v1/auth/login` | Public | `200`, opaque token only after valid credentials |
| `POST /api/v1/auth/logout` | Customer, Agent, Support, Admin | `204`, revokes the presented session |
| `POST /api/v1/accounts` | Public | `201`, Customer/BASIC account summary |
| `GET /api/v1/accounts/me` | Customer, Agent, Support, Admin | `200`, own safe profile |
| `GET /api/v1/accounts/{accountId}` | Support, Admin | `200`, safe target profile |
| `GET /api/v1/accounts/{accountId}/blocks` | Support | `200`, newest-first history |
| `POST /api/v1/accounts/{accountId}/blocks` | Support | `201`, manual block with audit |
| `POST /api/v1/accounts/{accountId}/blocks/{blockId}/lift` | Support | `200`, selected manual block lifted |
| `GET /api/v1/wallet/balance` | Customer, Agent | `200`, available and held EGP |
| `GET /api/v1/wallet/movements?cursor&limit` | Customer, Agent | `200`, stable keyset-paginated ledger history |
| `POST /api/v1/agents/cash-top-ups` | Agent | `201` new transfer, `200` matching replay |

All sensitive request/response DTOs are explicit. Registration rejects unknown fields, so clients cannot set role, verification level, account ID, wallet, or credential hash. Login and registration requests redact `toString`; token response rendering also redacts its token. Errors do not include exception messages, SQL, stack traces, provider payloads, or credentials.

## Wallet and D47 status

D47 was already implemented below HTTP through `AccountCashTopUpService`, `WalletPort.cashTopUp`, and the JPA Wallet adapter. Persisted Agent/Customer roles are checked, source/destination wallets are locked in stable ID order, insufficient funds is rejected after locking, and the transfer record, balanced ledger entries, and audit fact commit together. Agent/key replay returns the original transfer; changed material conflicts. Existing `WalletCashTopUpIT` covers matching replay, changed-material conflict, role rejection, insufficient funds, auditing, and concurrent spending.

This branch reuses that service for the Agent endpoint. New Wallet reads resolve only the authenticated Customer or Agent's own wallet. Available and held balances are ledger-derived. Movement history aggregates finalized movements for that wallet and pages by `(occurred_at, movement_id)` without exposing ledger account IDs. No migration was added.

This does not complete HC-04's required competing-payment reservation case, the Payment-to-Wallet end-to-end transaction, card funding, or account verification. The card credit operation in base `develop` is the internal confirmed-credit seam; public provider confirmation waits for PR #46.

## Error and validation behavior

The REST advice emits sanitized `application/problem+json` errors. Invalid request and path values map to 400; generic login failure and missing/invalid session map to 401; disallowed roles map to 403; absent resources map to 404; duplicate registration, block-state conflicts, and idempotency conflicts map to 409; insufficient funds maps to 422; unexpected failures map to a generic 500. Exact amount input is a decimal string, never a JSON floating-point value. D47 requires a token-shaped `Idempotency-Key` and strictly positive EGP amount; no business min/max is introduced.

## Decisions and remaining dependencies

- D15 account verification remains disabled by default and no verification write API is present. PR #43 is still open.
- AQ-03/D20/E08 card-funding provider outcomes and limits remain pending. No card endpoint or synthetic production provider path was invented. PR #46 is still open.
- E03/E04 defaults remain pending instructor confirmation. E06 remains disabled; E02/E05 remain unspecified.
- Admin Agent provisioning has no available approved Accounts contract. Public registration cannot create privileged roles.
- Support payment search and Payment HTTP endpoints belong to the Payment owner and are absent from current `develop` contracts.
- No schema migration is needed for this work. The base branch includes V1–V11. PR #43 carries V12/V13 and PR #46 carries V14; those migration branches remain separate and are not copied into this PR.
- No Payment/Fraud/Audit/Notifications/Catalog/provider implementation was rewritten. The Spring principal/context is the reusable trusted actor boundary for later Payment controllers.

The deployment smoke checks health and generated OpenAPI only; it does not exercise authenticated workflows, provider calls, or bill payment. Authenticated HTTP function flows for registration, login, profile, Wallet balance/history, D47 Agent cash top-up/replay, Support block management, Admin lookup, and logout are covered by `SecurityRestApiIT` against the assembled application and PostgreSQL, not by the container health smoke. Card funding and verification write flows are unavailable while #46 and #43 remain open.

Local verification on 17 December 2026 passed `mvnw -B clean verify`: 353 unit tests and 229 PostgreSQL integration tests, with zero failures, errors, or skips. JaCoCo reports 2,731/2,964 lines covered (92.14% aggregate) and all configured domain coverage checks pass; Checkstyle reports zero violations. Maven report-guard tests passed (9), Flyway migration-guard tests passed (7), and the packaged artifact's 11 migrations were confirmed applied in the isolated Compose PostgreSQL database. OpenAPI validation passed 408 contract assertions and 76 request/response examples; Redocly emitted the existing license and localhost-server warnings. Python provider-runner tests passed (6) and ElectroCo mock tests passed (6). Docker smoke regressions passed (4); isolated Compose config, both image builds, service health, generated OpenAPI, and provider health passed. `git diff --check` passed. The HTTP integration tests exercise the implemented account and Wallet boundary; no complete Payment end-to-end flow is claimed.
