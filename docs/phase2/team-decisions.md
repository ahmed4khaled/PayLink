# Phase 2 team decision register

Revision date **3 December 2026**. Approval evidence is the requester’s report that Ahmed Khaled, Sama Sayed, and Basmala Ahmed agreed on the technical direction on that date (E21). It supplies neither individual signatures nor instructor answers.

Apply authority in this order: mandatory Student Brief, documented instructor clarifications, compatible prior resolutions, latest team decisions, earlier recommendations, and new proposals. Business-policy proposals stay out of production code and schema until cleared. See the [official-source matrix](student-brief-traceability.md), [TA register](instructor-clarifications.md), and [ownership and roadmap](development-roadmap.md).

## Team decisions D01–D46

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
| D13 | Accepted with implementation constraints | Credit 40% of service fee exactly once on eligible successful completion. Record commission and post it with capture in one transaction. D19 blocks activating agent-assisted payment. |
| D14 | Accepted with implementation constraints | Customer registration uses full name, normalized unique phone and password. Phone is the login lookup key, with separate internal ID. Clarify privileged provisioning and graded scope separately. AQ-01, AQ-04, E02. |
| D15 | Team-approved proposal awaiting TA confirmation | Audited mock verification approved by an authorized Admin. AQ-02. |
| D16 | Accepted | Internal Spring Security with database-backed sessions. AQ-04. Session policies E03–E06 are separate. |
| D17 | Accepted with implementation constraints | Argon2id preferred, BCrypt fallback only for compatibility, with a detectable encoder policy. Never store plaintext credentials. |
| D18 | Accepted with implementation constraints | RBAC, resource ownership and explicit agent authority. Contract for the agent subject and authority is gated by D19. |
| D19 | Blocked pending clarification | Agent-assisted payment funding, consent/authority and limits subject. No choice between customer-funded and agent-funded payments. Do not block unrelated customer development. FR-17, E07. |
| D20 | Accepted with implementation constraints | Deterministic HTTP mock card provider with approve/decline/timeout and stable merchant reference. AQ-03, E08. Top-up limits remain unspecified. |
| D21 | Accepted | Unique customer/idempotency key plus canonical fingerprint. Replay returns the original result without another payment or movement. Changed intent conflicts. FR-10, HC-01. |
| D22 | Team-approved proposal awaiting TA confirmation | Daily limits include principal and service fee. AQ-14. |
| D23 | Team-approved proposal awaiting TA confirmation | Count FundsHeld, SentToBiller, Unknown and Completed in daily exposure. Remove exposure on confirmed failure **and** financial release. Admission date attribution is provisional E09. AQ-14. |
| D24 | Accepted | `Africa/Cairo` business dates and configurable schedule zone, UTC instants in storage. AQ-11. |
| D25 | Team-approved proposal awaiting TA confirmation | Apply single-payment bounds to principal only. FR-18, AQ-14. |
| D26 | Team-approved proposal awaiting TA confirmation | Rolling 60 seconds, sixth distinct attempt blocks for ten minutes. Include rejected attempts, exclude identical idempotent replays. Exact boundaries and subject still open. Preserve the recorded AQ-14 interpretation. E10. |
| D27 | Accepted with implementation constraints | Stop new admissions for blocked accounts. Allow admitted payments to resolve normally. Confirm grading interpretation of manual blocks. AQ-10. |
| D28 | Accepted with implementation constraints | Preserve funds in Unknown. Prior user-approved +1/+5/+15 offsets from first Unknown entry are retained, with TA confirmation pending. Query status only, never automatically resubmit or refund. AQ-08, AQ-15. |
| D29 | Accepted | A confirmed failure requires financial release and Failed → Refunded. Completed-payment refunds are optional and deferred. AQ-07, AQ-12. |
| D30 | Accepted with implementation constraints | Server-issued quote with configurable five-minute validity and reconfirmation for changed payment information. Keep approved amounts and evidence attached to the admitted payment. AQ-06. |
| D31 | Accepted with implementation constraints | One bounded bill inquiry and explicit client retry, without a hold. Do not transfer the brief’s 10-second live **payment** timeout into inquiry policy. AQ-05, E19. |
| D32 | Accepted | Independent ElectroCo, AquaCo and TopUpNet HTTP mocks in Compose. Distinct wire formats and failure behavior. NetCo optional. |
| D33 | Proposed | Timestamped HMAC-SHA256 using stable provider event identity. Keep secrets outside source. Mock contract and freshness policy require verification. AQ-09. |
| D34 | Accepted with implementation constraints | Deduplicate by provider/event ID and fingerprint. Acknowledge matching duplicates with audit. Flag conflicting content without another movement. |
| D35 | Accepted | Scheduled daily reconciliation at configurable 02:00 Cairo time plus authorized manual trigger. FR-26. |
| D36 | Accepted with implementation constraints | Store discrepancies for review. A conflict with Failed is reported. Only definitive evidence can resolve Unknown using the Payment transition port. E13–E14. |
| D37 | Accepted | Preserve an executable ElectroCo V1 baseline, then prove V2 changes only its integration files/configuration and tests. |
| D38 | Superseded | E01 is authoritative for channel selection. D39/AQ-16 track retry scope separately. |
| D39 | Team-approved proposal awaiting TA confirmation | One initial attempt plus three retries for all supported channels, then Undelivered. The brief explicitly covers failed SMS/email. Push scope and general attempt interpretation remain with the TA. Delivery failure cannot roll back a payment. |
| D40 | Accepted | REST under `/api/v1`, OpenAPI, consistent errors, validation, authorization and explicit money representations. |
| D41 | Accepted | Simple HTML/CSS/JavaScript. Frontend owner open (E18). |
| D42 | Accepted with implementation constraints | Feature branches, reviewed PRs, green CI, develop integration and approved main releases. Required status checks are intended policy. Repository settings are outside this revision. |
| D43 | Accepted | Preserve genuine TDD and development history with merge commits. |
| D44 | Accepted with implementation constraints | 80% internal target, official final delivery strictly above 70% domain line coverage in CI. No foundation percentage gate. TDD owners are Ahmed (Payment Idempotency), Sama (Wallet Concurrency), Basmala (Fee Calculation). |
| D45 | Accepted with implementation constraints | Future GitHub Actions local deployment on a self-hosted runner with Compose on approved main after CI. Check health, identify version, document rollback. No deployment pipeline or runner setup in this revision. ADR-005. |
| D46 | Accepted | ChatGPT planning, Codex implementation, automated tests, human review and reviewed PRs. Preserve actual evidence. Brief §5 requires naming the actual AI tool in commit messages when it writes more than half the change. |

## Additional decisions and open topics

| ID | Status | Record and cross-reference |
|---|---|---|
| E01 | Accepted with implementation constraints | Support SMS, Email and Push per §3.1. SMS and Push required on successful and failed outcomes per FR-22. D39 still governs unapproved extensions to retry scope. |
| E02 | Proposed | Secure demo provisioning of privileged accounts. Sama. AQ-04/D14/D16. |
| E03 | Proposed | Maximum eight-hour session lifetime, 30-minute inactivity timeout. Sama. D16. |
| E04 | Deferred | Concurrent session policy. Sama. D16. |
| E05 | Deferred | Password reset policy. Sama. D16. |
| E06 | Proposed | Five failed logins followed by a configurable 15-minute restriction. Sama. D16. |
| E07 | Superseded | Earlier customer-funded preference replaced by D19 deferral. |
| E08 | Accepted with implementation constraints | No credit for an uncertain card top-up. Query the same merchant reference and prevent duplicate provider charges and local credits. D20. |
| E09 | Proposed | Attribute daily exposure to admission business date. D23–D24. |
| E10 | Team-approved proposal awaiting TA confirmation | Same velocity rule and pending interpretation as D26/AQ-14. |
| E11 | Proposed | Promotion start inclusive, end exclusive, prevent conflicting overlaps. FR-16/D24. |
| E12 | Blocked pending clarification | Lost TopUpNet callback handling. Preserve no premature release. D28/D32. |
| E13 | Blocked pending clarification | Define definitive settlement evidence and treatment of absence. D36. |
| E14 | Proposed | Settlement import idempotency contract, file identity and revisions still open. D36. |
| E15 | Accepted | Ahmed owns Audit. Every developer emits auditable facts for their own feature. |
| E16 | Accepted | Ahmed owns limits and payment support/search. Sama owns auth, account blocking and account support. Basmala owns catalog, fees, promotions and reconciliation operations. |
| E17 | Proposed | Agree on throughput measurement methodology and what counts as a payment. Brief §3.3. |
| E18 | Proposed | Assign frontend ownership. D41. |
| E19 | Blocked pending clarification | Exact inquiry timeout. D31. |
| E20 | Accepted | Flyway, Hibernate validation, transactions, pessimistic locks and real PostgreSQL integration tests. D06/D12. |
| E21 | Accepted with implementation constraints | User-reported agreement by Ahmed, Sama and Basmala on 3 December 2026. No independent evidence of signatures or instructor assent. |

## AQ continuity

[Phase 1 AQ-01–AQ-16](../requirements.md#6-ai-questions-decisions--open-questions) remains the historical record. The table below carries forward its context and states what is now resolved within team scope.

| AQ | Phase 2 status | Preserved context and linked decision |
|---|---|---|
| AQ-01 | Accepted with implementation constraints | Prior brief did not prescribe fields. D14 supplies registration fields by team decision. Confirm graded auth scope. |
| AQ-02 | Team-approved proposal awaiting TA confirmation | D15 offers audited Admin verification. Approval workflow/evidence needs confirmation. |
| AQ-03 | Accepted with implementation constraints | D20/E08 specify deterministic mock outcomes and uncertainty. Limits and provider details remain open. |
| AQ-04 | Accepted with implementation constraints | Preserve internal auth. D14 selects a phone key for the current registration contract. Privileged onboarding/reset remain E02/E05. |
| AQ-05 | Blocked pending clarification | Inquiry failure must not initiate payment. D31 bounds attempts, E19 leaves the deadline open. |
| AQ-06 | Accepted with implementation constraints | D30 selects expiration and reconfirmation. Change detection details remain a contract task. |
| AQ-07 | Deferred | Completed refund remains optional. Eligibility, amount, funding and reversal remain open. D29. |
| AQ-08 | Accepted | No refund after exhausted retries without definitive evidence. D28. |
| AQ-09 | Proposed | D33 is a mock contract proposal. D34 selects deduplication. |
| AQ-10 | Accepted with implementation constraints | D27 allows admitted payments to resolve. TA interpretation of manual blocks remains tracked. |
| AQ-11 | Accepted | D24 chooses Cairo local business dates and UTC instants. |
| AQ-12 | Deferred | Retain historical conditional single-Support-reviewer proposal with actor, reason, outcome, time and resulting movement audited. It applies only if AQ-07 is activated and approved. |
| AQ-13 | Accepted | Full principal plus fee hold per brief §2.2. D11. |
| AQ-14 | Team-approved proposal awaiting TA confirmation | Keep prior distinct-attempt interpretation. Fees, pending/released exposure and exact velocity boundaries await TA. D22–23/D25–26, E09–10. |
| AQ-15 | Accepted with implementation constraints | Keep previously approved +1/+5/+15 from first Unknown entry. Instructor confirmation remains pending. D28. |
| AQ-16 | Team-approved proposal awaiting TA confirmation | Brief §2.6 explicitly covers SMS/email. Generalized push retries and counting remain D39. |

## Corrections carried forward

Phase 1 PDFs and diagrams remain historical. The Phase 2 draft documents distinguish designed authentication from executable code, record velocity before early rejection, replace wallet-only postings with counterparty accounts, separate mandatory delivery from retry policy, preserve Unknown holds and optional refund deferral, and record JPA, module ownership and migration coordination. The current source review found the official Student Brief PDF outside the worktree. The new matrix supersedes older traceability statements for Phase 2 only.
