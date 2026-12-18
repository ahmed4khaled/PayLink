# Phase 2 team decision register

Revision date **17 December 2026**. E21 records the requester's report of team agreement on 3 December. Ahmed approved the Fraud baseline on 8 December and the eight Payment and REST decisions below on 13 December. On 17 December, Sama accepted technical recommendations for D15 and E02–E06 as member-level proposals. This records neither full team approval nor instructor approval. Academic confirmation and cross-owner coordination remain separate.

Apply authority in this order: official Student Brief, explicit instructor clarifications, latest explicitly approved team decisions, compatible prior team decisions, and unapproved proposals. For the Fraud decisions labeled Ahmed-approved, use the recorded baseline for implementation and track grading interpretation separately. Business-policy proposals stay out of production code and schema until cleared. See the [official-source matrix](student-brief-traceability.md), [TA register](instructor-clarifications.md), and [ownership and roadmap](student-brief-traceability.md).

## Decision register D01–D49

| ID | Status | Decision, limits, and related records |
|---|---|---|
| D01 | Accepted | Build the layered modular monolith first and retain a reproducible baseline before documented architecture evolution. ADR-001, brief §3.4. |
| D02 | Accepted | Package by feature under `com.paylink.paylink`, using `api`, `domain`, `application`, `infrastructure` and `web` where useful. |
| D03 | Accepted | Synchronous Java interfaces, suitable asynchronous events, and HTTP at public/provider boundaries. ADR-002. |
| D04 | Accepted with implementation constraints | Evolve Notifications and Reconciliation through RabbitMQ, a transactionally written outbox and idempotent consumers. Same-deployable consumers are the initial deployment proposal. Independent deployment acceptance is pending TA clarification. |
| D05 | Accepted | Shared PostgreSQL with explicit module ownership and owner-mediated writes. ADR-003. |
| D06 | Accepted | Spring Data JPA/Hibernate is primary and supersedes direct Spring JDBC. Flyway SQL remains authoritative. A direct JDBC or native-SQL business persistence exception needs separate justification and approval. JDBC infrastructure and test instrumentation remain legitimate. ADR-004, E20. |
| D07 | Accepted | Incremental Flyway production migrations accompany features. This revision has test fixtures only. |
| D08 | Accepted | Ahmed allocates versions, dependencies and merge order. Each developer writes migrations for owned tables. Sama verifies migrations through CI. |
| D09 | Accepted with implementation constraints | Append-only balanced double-entry operational ledger with wallet buckets and appropriate counterparty accounts. ADR-003. |
| D10 | Accepted | EGP with `BigDecimal` and `NUMERIC(18,2)`. Use `HALF_UP` for calculated monetary results and reject invalid supplied precision before persistence. No floating-point money. Foundation `Money` remains exact arithmetic. |
| D11 | Accepted | Hold principal plus service fee. AQ-13, brief §2.2. |
| D12 | Accepted with implementation constraints | PostgreSQL transactions and JPA pessimistic row locking in a deterministic order. Validate balance after acquiring locks. Never hold a financial lock across an HTTP request. |
| D13 | Accepted with implementation constraints | Credit 40% of the service fee exactly once on eligible successful completion. Record commission and post it with capture in one transaction to the agent payer’s wallet under D19. |
| D14 | Accepted with implementation constraints | Customer registration uses full name, normalized unique phone and password. Phone is the login lookup key, with separate internal ID. D19 selects the agent provisioning authority. Demo credential details and graded scope remain separate. AQ-01, AQ-04, E02. |
| D15 | Member-accepted proposal; TA confirmation pending | Proposed audited BASIC-to-VERIFIED transition by a trusted Admin, recording evidence reference, timestamp and Admin identity. Self-verification is rejected. Implementation is gated off by default until the instructor confirms the approval actor/evidence workflow. AQ-02. |
| D16 | Accepted; bearer implementation approved by Ahmed 2026-12-13; technical policy adopted for implementation 2026-12-13 | Internal database-backed opaque bearer sessions. Generate 256-bit tokens with `SecureRandom`, persist SHA-256 digests only, and enforce absolute expiry, idle expiry and revocation. Derive `ActorContext` from current Accounts-owned identity and role facts. Ignore client-supplied payer IDs and roles as identity. Allow concurrent sessions on separate devices; logout revokes the presented session. JWT/external identity are out of scope. Session policy E03/E04 and failure lockout E06 remain subject to instructor confirmation; adopted defaults are recorded in the Authentication design. |
| D17 | Accepted with implementation constraints | Argon2id preferred, BCrypt fallback only for compatibility, with a detectable encoder policy. Never store plaintext credentials. |
| D18 | Accepted with implementation constraints | RBAC and resource ownership. Authorized Admins provision agents. Customer self-registration grants only the Customer role. Agents may pay bills for others using their own wallet and may fund a customer wallet through D47. Bill payment grants no permission to debit another wallet. D19/D47. |
| D19 | Team Accepted — Instructor Confirmation Pending where applicable | Customers and agents each have a personal wallet and share one payment workflow. The authenticated payer funds the full payment and is the subject of balance, daily limit, velocity and block checks, holds, capture, release and failed-payment refunds. Agents can pay bills on behalf of others and receive 40% of the service fee exactly once at successful completion in the financial transaction. Authorized Admins alone create agents. Customers self-register. The payer is distinct from the bill owner and biller subscriber identifier. External cash arrangements are outside bill payment. FR-17, D13/D18, E07. |
| D20 | Accepted with implementation constraints | Deterministic HTTP mock card provider with approve/decline/timeout and stable merchant reference. AQ-03, E08. Top-up limits remain unspecified. |
| D21 | Team-accepted scope; current request identity approved by Ahmed 2026-12-13 | Unique `(payer_account_id, idempotency_key)` from the authenticated payer and client key. For current `PayCommand`, compare the immutable accepted `QuoteId` stored on the original payment. Same quote returns the original reference and current state. Different quote conflicts with HTTP 409. Different payers can reuse a key. A different key per payer follows normal admission including any existing quote-consumption requirements. Resolve replay before quote expiry, block, fraud, Wallet or provider effects. Concurrent identical requests converge on one logical payment. Preserve fingerprint columns and migrations. The current path requires no SHA-256 fingerprint. Revisit if the command gains intent-bearing fields or an authoritative requirement mandates a stored fingerprint. FR-10, HC-01. |
| D22 | Ahmed-approved implementation baseline · TA pending | Calculate projected Cairo business-day exposure before admitting a new hold. Add principal plus fee and permit equality with the daily limit of EGP 5,000.00 for BASIC or EGP 30,000.00 for VERIFIED. FR-18, AQ-14. |
| D23 | Ahmed-approved implementation baseline · TA pending | Include FUNDS_HELD, SENT_TO_BILLER, UNKNOWN and COMPLETED. Include FAILED while the associated funds remain held. Exclude INITIATED without a financial hold, REJECTED and REFUNDED after confirmed financial release. Provider failure alone leaves exposure in place. Restore capacity only when the release takes effect. D29, E09, AQ-14. |
| D24 | Accepted | `Africa/Cairo` business dates and configurable schedule zone, UTC instants in storage. AQ-11. |
| D25 | Ahmed-approved implementation baseline · TA pending | Apply inclusive EGP 5.00 to EGP 10,000.00 bounds to principal alone. Service fees are excluded from the single-payment comparison. FR-18, AQ-14. |
| D26 | Ahmed-approved implementation baseline · TA pending | Count each distinct authenticated, valid new initiation that reaches attempt recording, including attempts later rejected for financial limits, insufficient funds or provider failure. Exclude identical replays, idempotency conflicts, unauthenticated or malformed requests, and requests rejected by an already-active block. Count the current qualifying attempt exactly once. D19, D21, D27, D48, E10, AQ-14. |
| D27 | Accepted; Payment boundary approved by Ahmed 2026-12-13 | Reject a new payment for an actively blocked payer with HTTP 403 `ACCOUNT_BLOCKED` before creating a payment, recording a qualifying attempt, holding funds or submitting to a provider. Preserve identical replay, authorized lookup and safe outcome resolution for existing payments. An existing velocity block cannot be renewed by a blocked request (D48). Confirm grading interpretation of manual blocks. AQ-10. |
| D28 | Accepted with implementation constraints | Preserve funds in Unknown. Prior user-approved +1/+5/+15 offsets from first Unknown entry are retained, with TA confirmation pending. Query status only, never automatically resubmit or refund. AQ-08, AQ-15. |
| D29 | Accepted | A confirmed failure requires financial release and Failed → Refunded. Completed-payment refunds are optional and deferred. AQ-07, AQ-12. |
| D30 | Accepted with implementation constraints | Server-issued quote with configurable five-minute validity and reconfirmation for changed payment information. Keep approved amounts and evidence attached to the admitted payment. AQ-06. |
| D31 | Ahmed-approved implementation baseline 2026-12-13 · E19 instructor confirmation pending | Use a provider-specific configurable inquiry deadline, default five seconds. An inquiry timeout creates no accepted quote, payment or hold and maps to HTTP 503 as unavailable. Keep the separate ten-second payment submission timeout. This update adds no retry policy. AQ-05, E19. |
| D32 | Accepted | Independent ElectroCo, AquaCo and TopUpNet HTTP mocks in Compose. Distinct wire formats and failure behavior. NetCo optional. |
| D33 | Proposed | Timestamped HMAC-SHA256 using stable provider event identity. Keep secrets outside source. Mock contract and freshness policy require verification. AQ-09. |
| D34 | Accepted with implementation constraints | Deduplicate by provider/event ID and fingerprint. Acknowledge matching duplicates with audit. Flag conflicting content without another movement. |
| D35 | Accepted | Scheduled daily reconciliation at configurable 02:00 Cairo time plus authorized manual trigger. FR-26. |
| D36 | Accepted with implementation constraints | Store discrepancies for review. A conflict with Failed is reported. Only definitive evidence can resolve Unknown using the Payment transition port. E13–E14. |
| D37 | Accepted | Preserve an executable ElectroCo V1 baseline, then prove V2 changes only its integration files/configuration and tests. |
| D38 | Superseded | E01 is authoritative for channel selection. D39/AQ-16 track retry scope separately. |
| D39 | Team-approved proposal awaiting TA confirmation | One initial attempt plus three retries for all supported channels, then Undelivered. The brief explicitly covers failed SMS/email. Push scope and general attempt interpretation remain with the TA. Delivery failure cannot roll back a payment. |
| D40 | Accepted; Payment REST details approved by Ahmed 2026-12-13 | REST under `/api/v1`, OpenAPI, validation, authorization and explicit money representations. For Payment, use the status mapping, UUID correlation rules and customer-safe code policy below. |
| D41 | Accepted | Simple HTML/CSS/JavaScript. Frontend owner open (E18). |
| D42 | Accepted with implementation constraints | Feature branches, reviewed PRs, green CI, develop integration and approved main releases. `Build and Test` remains the required aggregate CI status on develop and main. The workflow preserves its context; repository rulesets are not modified by AH-CI-01. |
| D43 | Accepted | Preserve genuine TDD and development history with merge commits. |
| D44 | Accepted with implementation constraints | CI enforces strictly above 70% line coverage over production classes in feature-module `domain` packages, including nested domain subpackages and future owner modules. This package gate does not claim coverage of all application-layer business orchestration. JaCoCo includes unit and PostgreSQL integration test data; workflow guards reject missing execution data or an empty analyzed scope. 80% remains an internal improvement target, not a mandatory gate. TDD owners are Ahmed (Payment Idempotency), Sama (Wallet Concurrency), Basmala (Fee Calculation). |
| D45 | Accepted with implementation constraints | Future GitHub Actions local deployment on a self-hosted runner with Compose on approved main after CI. Check health, identify version, document rollback. AH-CI-02 adds image build and Compose smoke checks; AH-CI-03 adds deployment only after runner approval. No deployment job or runner setup is part of AH-CI-01. ADR-005. |
| D46 | Accepted | ChatGPT planning, Codex implementation, automated tests, human review and reviewed PRs. Preserve actual evidence. Brief §5 requires naming the actual AI tool in commit messages when it writes more than half the change. |
| D47 | Team Accepted | Agent Cash Top-up. After receiving cash outside PayLink, an authorized agent transfers existing available funds from their own wallet to the identified customer wallet. Both postings, the transfer record and audit commit atomically. Validate funds under consistently ordered locks and deduplicate transfers. No fee, commission, balance overwrite or electronic money creation. Separate from bill payment. Sama. FR-4/5/25. |
| D48 | Ahmed-approved implementation baseline · TA pending | A velocity block expires ten minutes after the triggering attempt timestamp. Requests during an active block create no qualifying attempts and cannot renew or extend it. The velocity block ends when current time reaches its expiry. Independent administrative blocks follow their own lifecycle. Accounts owns persistent block creation and enforcement. D26–27, E10, FR-19/21. |
| D49 | Ahmed-approved implementation baseline | Select the first applicable outward reason in the order ACCOUNT_BLOCKED, VELOCITY_LIMIT_EXCEEDED, PAYMENT_BELOW_MINIMUM, PAYMENT_ABOVE_MAXIMUM, DAILY_LIMIT_EXCEEDED. Preserve every applicable internal reason and a valid velocity block request when a monetary rule also fails. An active-block exclusion produces no new velocity block request. Use explicit ordering independent of collection iteration. FR-18, D48. |

## Payment and REST approvals on 13 December 2026

| Approved by Ahmed | Existing decision | Implementation baseline |
|---|---|---|
| 1. Inquiry timeout | D31 / E19 | Configurable five-second implementation default. E19 awaits instructor confirmation. |
| 2. HTTP response mapping | D40 | 201 for an accepted quote or newly persisted payment, 200 for identical replay or owned lookup, 400 invalid request, 401 missing/invalid authentication, 403 disallowed role or active block, 404 absent/out-of-scope resource, 409 idempotency or applicable payer-state conflict, 410 expired quote, 422 definitive inquiry refusal, 503 unavailable inquiry, and 500 sanitized unexpected error. A persisted uncertain payment returns `PaymentView(UNKNOWN)`. See the [REST error and validation behavior](security-rest-apis.md#error-and-validation-behavior) and [OpenAPI contract](../api/openapi.yaml). AH-008 must provide the new-versus-replay disposition. |
| 3. Authentication | D16 | Opaque bearer sessions. Sama owns implementation and session-policy coordination. |
| 4. Correlation ID | D40 | Accept and return a valid non-nil `X-Correlation-Id` UUID, generate one when absent, and consistently reject malformed values. Propagate through application services, audit and appropriate logs. Correlation is distinct from authentication, payment identity, provider correlation and idempotency. |
| 5. Active account blocks | D27 / D48 | Pre-admission 403 `ACCOUNT_BLOCKED`. |
| 6. Persisted rejection boundaries | D21 / D26 / D27 / D40 | Authentication, invalid requests, active blocks, missing or out-of-scope quotes, expired quotes and idempotency conflicts create no payment. A valid newly admitted request rejected by single-payment, daily-exposure, velocity or insufficient-funds rules persists as `REJECTED`. Preserve and commit required attempt, history, audit and block effects with the business rejection. |
| 7. Customer-safe result codes | D40 / D49 | Keep explicit allowlists for HTTP problems and PaymentView results. Initial direction: `ACCOUNT_BLOCKED` is an HTTP problem code, `INSUFFICIENT_FUNDS`, `DAILY_LIMIT_EXCEEDED`, `PAYMENT_BELOW_MINIMUM`, `PAYMENT_ABOVE_MAXIMUM`, `VELOCITY_LIMIT_EXCEEDED`, `BILLER_DECLINED` and `BILLER_TIMEOUT` are persisted result codes in their applicable states. Keep raw provider and internal details private. Review the complete list and adapter translations with implementation. |
| 8. Idempotency request identity | D21 | Stored accepted `QuoteId` comparison for the current command. |

## Additional decisions and open topics

| ID | Status | Record and cross-reference |
|---|---|---|
| E01 | Accepted with implementation constraints | Support SMS, Email and Push per §3.1. SMS and Push required on successful and failed outcomes per FR-22. D39 still governs unapproved extensions to retry scope. |
| E02 | Member-accepted proposed technical contract; instructor/graded scope pending | Demo Admin and Support provisioning is implemented only under the `demo` profile, outside `prod`, with an explicit enable flag and externally supplied credentials. It defaults off, uses Argon2id, and skips existing matching-role accounts without overwriting them. No public privileged registration or committed credential. Sama. AQ-04/D14/D16. |
| E03 | Proposed; technical default adopted for this implementation, instructor confirmation pending | Maximum eight-hour absolute lifetime and 30-minute inactivity timeout, configurable. Sama. D16. |
| E04 | Deferred; technical default adopted for this implementation, instructor confirmation pending | Multiple concurrent sessions are allowed; each session is independently revocable. Sama. D16. |
| E05 | Deferred; outside this implementation | Password reset policy, identity proof and reset expiry remain unspecified. Sama. D16. |
| E06 | Member-accepted proposed policy; implementation disabled pending instructor confirmation | Proposed five consecutive failures followed by a configurable 15-minute lockout. Atomic persisted counter, expiry reset, success reset and generic errors are implemented behind `paylink.auth.lockout.enabled=false`; no lockout is active by default. Manual and velocity blocks remain separate. Sama. D16. |
| E07 | Superseded by D19 | Earlier customer-funded delegated-payment preference was set aside by the previous D19 deferral. The 3 December 2026 decision resolves funding in favor of the agent’s own wallet and preserves paying on behalf of another person. |
| E08 | Accepted with implementation constraints | No credit for an uncertain card top-up. Query the same merchant reference and prevent duplicate provider charges and local credits. D20. |
| E09 | Ahmed-approved implementation baseline · TA pending | Attribute exposure to the original admission business date in Africa/Cairo and persist timestamps as UTC instants. Completion, failure, reconciliation and recovery leave attribution on the original date. D23–D24. |
| E10 | Ahmed-approved implementation baseline · TA pending | Count D26-qualified attempts with `attemptedAt > currentAttemptTime.minusSeconds(60)` and `attemptedAt <= currentAttemptTime`. The lower bound is exclusive and the upper bound inclusive. The velocity rule permits five qualifying attempts and rejects the sixth with a ten-minute block request under D48. FR-19, AQ-14. |
| E11 | Ahmed-approved implementation baseline (11 December 2026) | F-24-01 requires an active base rule and an active matching biller promotion on the supplied Cairo date, with start inclusive and end exclusive. Every qualifying row waives the fee. For overlapping qualifying rows, use the lowest UUID in PostgreSQL order as evidence (`promotion:<uuid>`). Runtime configuration and write-time overlap controls remain open. FR-16/D24. |
| E12 | Blocked pending clarification | Lost TopUpNet callback handling. Preserve no premature release. D28/D32. |
| E13 | Blocked pending clarification | Define definitive settlement evidence and treatment of absence. D36. |
| E14 | Proposed | Settlement import idempotency contract, file identity and revisions still open. D36. |
| E15 | Accepted | Ahmed owns Audit. Every developer emits auditable facts for their own feature. |
| E16 | Accepted | Ahmed owns limits and payment support/search. Sama owns auth, account blocking and account support. Basmala owns catalog, fees, promotions and reconciliation operations. |
| E17 | Team Accepted | Offer 100 payment requests/s for 60 seconds (6,000 target requests) to the actual application and mock billers with business and fraud rules enabled. Report actual accepted and completed throughput, eventual asynchronous outcomes and financial correctness. The official throughput acceptance definition remains pending. Sama coordinates and validates, Ahmed owns processing/concurrency/architecture, and Basmala owns representative mocks. Brief §3.3, [test plan](../release-readiness/Strict-Performance-Validation-Report.md). |
| E18 | Proposed | Assign frontend ownership. D41. |
| E19 | Instructor confirmation pending | D31 gives implementation a configurable, provider-specific inquiry deadline with a five-second default. Instructor confirmation of the academic requirement remains pending. |
| E20 | Accepted | Flyway, Hibernate validation, transactions, pessimistic locks and real PostgreSQL integration tests. D06/D12. |
| E21 | Accepted with implementation constraints | User-reported agreement by Ahmed, Sama and Basmala on 3 December 2026. No independent evidence of signatures or instructor assent. |

## Decision revision history

The team’s approval date for D19, D21, D47 and E17 is **3 December 2026**, as reported by the requester.

| Record | Previous position | Effect of the approval |
|---|---|---|
| D19 / D18 / E07 | D19 deferred both funding models and the fraud subject. D18 deferred the agent authority contract to D19. E07 recorded the earlier delegated customer-funded preference. | D19 selects self-funding and Admin provisioning. D18 retains RBAC and ownership. E07 remains historical because payment authority no longer includes debiting a customer wallet. |
| D21 | The 3 December team baseline selected payer/key uniqueness and a separately stored canonical request fingerprint. | On 13 December Ahmed kept the payer/key scope and selected the stored immutable `QuoteId` comparison for current `PayCommand`. The existing brief review records no prescribed hash format. The fingerprint columns remain available, and the new comparison does not govern callback deduplication under D34. |
| D47 | New decision. FR-4 already included agent cash funding. | Defines the electronic movement as an atomic wallet-to-wallet transfer. |
| E17 | Proposed. Workload and measurement were open. | The test method is Team Accepted. The official acceptance interpretation still awaits instructor confirmation. |
| D22–D23, D25–D26, E09–E10, D48–D49 | Amount bases, attribution, qualification and window endpoints were provisional. Block lifecycle and outward reason ordering had no dedicated records. | On 8 December Ahmed approved the internal Fraud baseline and assigned D48 to the fixed velocity block and D49 to reason precedence. Grading questions remain in the TA register. |
| D15, E02–E06 | Proposed technical policies awaiting team or instructor confirmation. | On 17 December Sama accepted the supplied recommendations as member-level proposals. Verification and failed-login lockout code remains disabled by default pending instructor confirmation; demo privileged provisioning requires an explicit non-production profile and opt-in. E03/E04 defaults were already implemented. E05 remains deferred. No instructor approval is inferred. |

## AQ continuity

[Phase 1 AQ-01–AQ-16](../requirements.md#6-ai-questions-decisions--open-questions) remains the historical record. The table below carries forward its context and states what is now resolved within team scope.

| AQ | Phase 2 status | Preserved context and linked decision |
|---|---|---|
| AQ-01 | Accepted with implementation constraints | Prior brief did not prescribe fields. D14 supplies registration fields by team decision. Confirm graded auth scope. |
| AQ-02 | Member-accepted proposal awaiting TA confirmation | D15 proposes audited Admin verification with evidence reference, timestamp and trusted Admin identity. The code is gated off until the instructor confirms the approval/evidence workflow. |
| AQ-03 | Accepted with implementation constraints | D20/E08 specify deterministic mock outcomes and uncertainty. Limits and provider details remain open. |
| AQ-04 | Accepted with implementation constraints | Internal auth and D14 phone lookup are implemented as an internal capability. D19 resolves who may create agents. E02 now has a member-accepted, demo-only Admin/Support provisioner behind profile and enablement gates. Reset remains deferred under E05; graded auth scope and instructor confirmation remain open. |
| AQ-05 | Ahmed-approved implementation baseline · Instructor confirmation pending | Inquiry failure creates no accepted quote, payment or hold. D31 defines the deadline. E19 tracks instructor confirmation and adds no retry policy. |
| AQ-06 | Accepted with implementation constraints | D30 selects expiration and reconfirmation. Change detection details remain a contract task. |
| AQ-07 | Deferred | Completed refund remains optional. Eligibility, amount, funding and reversal remain open. D29. |
| AQ-08 | Accepted | No refund after exhausted retries without definitive evidence. D28. |
| AQ-09 | Proposed | D33 is a mock contract proposal. D34 selects deduplication. |
| AQ-10 | Accepted with implementation constraints | D27 allows admitted payments to resolve. TA interpretation of manual blocks remains tracked. |
| AQ-11 | Accepted | D24 chooses Cairo local business dates and UTC instants. |
| AQ-12 | Deferred | Retain historical conditional single-Support-reviewer proposal with actor, reason, outcome, time and resulting movement audited. It applies only if AQ-07 is activated and approved. |
| AQ-13 | Accepted | Full principal plus fee hold per brief §2.2. D11. |
| AQ-14 | Ahmed-approved implementation baseline · TA pending | D22–D23, D25–D26 and E09–E10 settle implementation of the fee bases, exposure, admission date, qualifying attempts and rolling window. D48–D49 add fixed block lifecycle and deterministic reason precedence. Grading interpretation remains open. |
| AQ-15 | Accepted with implementation constraints | Keep previously approved +1/+5/+15 from first Unknown entry. Instructor confirmation remains pending. D28. |
| AQ-16 | Team-approved proposal awaiting TA confirmation | Brief §2.6 explicitly covers SMS/email. Generalized push retries and counting remain D39. |

## Team approval update — Velocity decisions (2026-12-13)

Under the team's explicit authorization on 13 December, the following technical choices are approved for implementation and review. This update supersedes the earlier Ahmed-only approval labels for these choices. It does not claim an instructor response.

| Decision | Team-approved choice | Technical basis and approval boundary |
|---|---|---|
| D26 | Count each distinct authenticated, valid new initiation exactly once when it reaches attempt recording, including later limit, insufficient-funds or provider rejection. Exclude malformed/unauthenticated requests, replay, idempotency conflict and a request rejected by an active block. | Counts real new payer intent without inflating velocity through retries or blocked attempts; attempt persistence stays in Fraud. Instructor grading interpretation remains pending. |
| E10 | Use `(currentAttemptTime - configured rollingWindow, currentAttemptTime]`; defaults are 60 seconds, five allowed attempts, sixth rejected. Threshold and window remain Fraud configuration. | Exclusive lower bound prevents counting an attempt exactly one full window old; inclusive upper bound includes the current attempt once. Instructor grading interpretation remains pending. |
| D48 | Set expiry to triggering attempt time plus configured block duration (default ten minutes). At expiry equality the block is inactive. While any block is active, do not record another qualifying attempt or renew/extend a block. Manual blocks keep their separate lifecycle. Accounts owns persistence/enforcement. | Fixed expiry prevents repeated requests extending a lockout; account-row serialization and active-block checks prevent duplicate active blocks. Instructor grading interpretation remains pending. |
| AQ-10 / D27 | Reject a new admission with `ACCOUNT_BLOCKED` before Payment or attempt effects; preserve idempotent replay, authorized lookup and outcome handling for already admitted work. | The block gate applies at admission only; it must not cancel valid work already admitted. Instructor grading interpretation for manual blocks remains pending. |
| AQ-14 | Apply the accepted Fraud basis as a whole: principal-only inclusive single bounds; projected daily exposure adds principal plus fee and permits equality; exposure remains for funds-held/sent/unknown/completed and failed while held, attributed to the original Cairo business date; restore capacity only after effective financial release; combine D26/E10 attempt rules and D48/D49 fixed expiry/reason order. | Keeps Fraud policy inputs consistent with the ledger and the payer's original admission date. These technical choices are team-approved; grading interpretation remains pending. |

The pending rows in `instructor-clarifications.md` remain open as grading questions. No recorded requirement makes instructor confirmation a prerequisite for code review or implementation. The active GitHub ruleset, rather than these grading questions, controls repository merging; see the recorded PR status in `prompt-log.md`.

## Corrections carried forward

Phase 1 PDFs, diagrams and the Phase 1 requirements pack remain historical for Fraud policy. The Phase 2 documents distinguish designed authentication from executable code, record qualifying attempts before later limit or financial rejection, replace wallet-only postings with counterparty accounts, separate mandatory delivery from retry policy, preserve Unknown holds and optional refund deferral, and record JPA, module ownership and migration coordination. The official Student Brief PDF remains outside the worktree. The Phase 2 matrix supersedes older traceability statements for Phase 2 only.

## Card funding implementation decisions — Finalization PR 2 (2026-12-17)

The implementation applies the already accepted D20/E08 technical behavior: deterministic combined charge operation, stable merchant reference, status query, and confirmed-only credit. It uses the existing Customer-only confirmed-card Wallet contract. It accepts only synthetic `test_` references in the mock flow and introduces no instructor-unapproved top-up limits. A 404 status lookup permits replay of the identical request under the same key because the mock atomically guarantees idempotency; known Unknown results are queried and never resubmitted. Provider I/O runs outside Wallet transactions. Durable top-up intent and provider reference are stored using V14, allocated after PR #43's V12/V13.

These choices document implementation mechanics and do not change the pending AQ-03 clarification. Instructor confirmation is still needed for graded top-up eligibility and any business limits.

## Cross-module academic implementation decisions, 18 December 2026

Ahmed authorized Admin creation, editing and disabling of promotions. Reject
overlapping active periods for a single biller. Cairo start dates are inclusive
and end dates exclusive. The Fees service serializes changes per biller in a
transaction. Existing rows and quote-time E11 evidence selection are preserved.
This supersedes the earlier open E11 write policy.

Ahmed authorized the TopUpNet mock HMAC envelope, configurable five-minute
freshness, key overlap and project-lifetime replay records. Payment applies
authenticated definitive evidence after checking the stored provider, correlation,
principal, subscriber fields, service and quote. Receipt, outcome, ledger and audit
commit together. An unmatched signed receipt is retained for investigation.
Production keys and external contracts require separate provider approval.

ElectroCo V2 uses the same provider code and V1 semantic validation. In the
academic V2 overlay POST /v2/operations carries operation and data for every
inquiry, payment or status call. transactionId and meterId replace correlation
and meterNumber. amountPiastres is an exact integer. X-ElectroCo-Mock-Signature
is lowercase hex HMAC-SHA256 of the exact request body under ELECTROCO_V2_SECRET.
The dedicated V2 mock rejects unsigned requests and V1 business routes. Use
docker-compose.electroco-v2.yml alongside both normal compose files to exercise
this optional deployment mode. Never share TopUpNet secrets with ElectroCo.
