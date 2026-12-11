# Phase 2 team decision register

Revision date **8 December 2026**. E21 records the requester’s report of team agreement on 3 December. Ahmed separately approved the eight Fraud decisions below on 8 December as the internal implementation baseline. Sama, Basmala and the TA have no recorded approval of that update.

Apply authority in this order: official Student Brief, explicit instructor clarifications, latest explicitly approved team decisions, compatible prior team decisions, and unapproved proposals. For the Fraud decisions labeled Ahmed-approved, use the recorded baseline for implementation and track grading interpretation separately. Business-policy proposals stay out of production code and schema until cleared. See the [official-source matrix](student-brief-traceability.md), [TA register](instructor-clarifications.md), and [ownership and roadmap](development-roadmap.md).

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
| D15 | Team-approved proposal awaiting TA confirmation | Audited mock verification approved by an authorized Admin. AQ-02. |
| D16 | Accepted | Internal Spring Security with database-backed sessions. AQ-04. Session policies E03–E06 are separate. |
| D17 | Accepted with implementation constraints | Argon2id preferred, BCrypt fallback only for compatibility, with a detectable encoder policy. Never store plaintext credentials. |
| D18 | Accepted with implementation constraints | RBAC and resource ownership. Authorized Admins provision agents. Customer self-registration grants only the Customer role. Agents may pay bills for others using their own wallet and may fund a customer wallet through D47. Bill payment grants no permission to debit another wallet. D19/D47. |
| D19 | Team Accepted — Instructor Confirmation Pending where applicable | Customers and agents each have a personal wallet and share one payment workflow. The authenticated payer funds the full payment and is the subject of balance, daily limit, velocity and block checks, holds, capture, release and failed-payment refunds. Agents can pay bills on behalf of others and receive 40% of the service fee exactly once at successful completion in the financial transaction. Authorized Admins alone create agents. Customers self-register. The payer is distinct from the bill owner and biller subscriber identifier. External cash arrangements are outside bill payment. FR-17, D13/D18, E07. |
| D20 | Accepted with implementation constraints | Deterministic HTTP mock card provider with approve/decline/timeout and stable merchant reference. AQ-03, E08. Top-up limits remain unspecified. |
| D21 | Team Accepted | Unique `(payer_account_id, idempotency_key)` with a separately stored canonical request fingerprint. Payer comes from the authenticated security context. A new key creates a new logical request. Identical replay returns the original identity and recorded result or current status. Changed intent returns HTTP 409. Different payers may reuse a key independently. Concurrent requests share one logical payment. Replays repeat no hold, capture, release, refund, biller submission, commission, daily-limit or velocity consumption. Ahmed. FR-10, HC-01. |
| D22 | Ahmed-approved implementation baseline · TA pending | Calculate projected Cairo business-day exposure before admitting a new hold. Add principal plus fee and permit equality with the daily limit of EGP 5,000.00 for BASIC or EGP 30,000.00 for VERIFIED. FR-18, AQ-14. |
| D23 | Ahmed-approved implementation baseline · TA pending | Include FUNDS_HELD, SENT_TO_BILLER, UNKNOWN and COMPLETED. Include FAILED while the associated funds remain held. Exclude INITIATED without a financial hold, REJECTED and REFUNDED after confirmed financial release. Provider failure alone leaves exposure in place. Restore capacity only when the release takes effect. D29, E09, AQ-14. |
| D24 | Accepted | `Africa/Cairo` business dates and configurable schedule zone, UTC instants in storage. AQ-11. |
| D25 | Ahmed-approved implementation baseline · TA pending | Apply inclusive EGP 5.00 to EGP 10,000.00 bounds to principal alone. Service fees are excluded from the single-payment comparison. FR-18, AQ-14. |
| D26 | Ahmed-approved implementation baseline · TA pending | Count each distinct authenticated, valid new initiation that reaches attempt recording, including attempts later rejected for financial limits, insufficient funds or provider failure. Exclude identical replays, idempotency conflicts, unauthenticated or malformed requests, and requests rejected by an already-active block. Count the current qualifying attempt exactly once. D19, D21, D27, D48, E10, AQ-14. |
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
| D47 | Team Accepted | Agent Cash Top-up. After receiving cash outside PayLink, an authorized agent transfers existing available funds from their own wallet to the identified customer wallet. Both postings, the transfer record and audit commit atomically. Validate funds under consistently ordered locks and deduplicate transfers. No fee, commission, balance overwrite or electronic money creation. Separate from bill payment. Sama. FR-4/5/25. |
| D48 | Ahmed-approved implementation baseline · TA pending | A velocity block expires ten minutes after the triggering attempt timestamp. Requests during an active block create no qualifying attempts and cannot renew or extend it. The velocity block ends when current time reaches its expiry. Independent administrative blocks follow their own lifecycle. Accounts owns persistent block creation and enforcement. D26–27, E10, FR-19/21. |
| D49 | Ahmed-approved implementation baseline | Select the first applicable outward reason in the order ACCOUNT_BLOCKED, VELOCITY_LIMIT_EXCEEDED, PAYMENT_BELOW_MINIMUM, PAYMENT_ABOVE_MAXIMUM, DAILY_LIMIT_EXCEEDED. Preserve every applicable internal reason and a valid velocity block request when a monetary rule also fails. An active-block exclusion produces no new velocity block request. Use explicit ordering independent of collection iteration. FR-18, D48. |

## Additional decisions and open topics

| ID | Status | Record and cross-reference |
|---|---|---|
| E01 | Accepted with implementation constraints | Support SMS, Email and Push per §3.1. SMS and Push required on successful and failed outcomes per FR-22. D39 still governs unapproved extensions to retry scope. |
| E02 | Proposed | Secure demo provisioning of privileged accounts. Sama. AQ-04/D14/D16. |
| E03 | Proposed | Maximum eight-hour session lifetime, 30-minute inactivity timeout. Sama. D16. |
| E04 | Deferred | Concurrent session policy. Sama. D16. |
| E05 | Deferred | Password reset policy. Sama. D16. |
| E06 | Proposed | Five failed logins followed by a configurable 15-minute restriction. Sama. D16. |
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
| E17 | Team Accepted | Offer 100 payment requests/s for 60 seconds (6,000 target requests) to the actual application and mock billers with business and fraud rules enabled. Report actual accepted and completed throughput, eventual asynchronous outcomes and financial correctness. The official throughput acceptance definition remains pending. Sama coordinates and validates, Ahmed owns processing/concurrency/architecture, and Basmala owns representative mocks. Brief §3.3, [test plan](development-roadmap.md#e17-performance-test-plan). |
| E18 | Proposed | Assign frontend ownership. D41. |
| E19 | Blocked pending clarification | Exact inquiry timeout. D31. |
| E20 | Accepted | Flyway, Hibernate validation, transactions, pessimistic locks and real PostgreSQL integration tests. D06/D12. |
| E21 | Accepted with implementation constraints | User-reported agreement by Ahmed, Sama and Basmala on 3 December 2026. No independent evidence of signatures or instructor assent. |

## Decision revision history

The team’s approval date for D19, D21, D47 and E17 is **3 December 2026**, as reported by the requester.

| Record | Previous position | Effect of the approval |
|---|---|---|
| D19 / D18 / E07 | D19 deferred both funding models and the fraud subject. D18 deferred the agent authority contract to D19. E07 recorded the earlier delegated customer-funded preference. | D19 selects self-funding and Admin provisioning. D18 retains RBAC and ownership. E07 remains historical because payment authority no longer includes debiting a customer wallet. |
| D21 | Accepted with customer/key uniqueness and a canonical fingerprint. | Payer/key uniqueness replaces the customer-only scope. The canonical quote/request contract and payment recovery rules continue to apply. |
| D47 | New decision. FR-4 already included agent cash funding. | Defines the electronic movement as an atomic wallet-to-wallet transfer. |
| E17 | Proposed. Workload and measurement were open. | The test method is Team Accepted. The official acceptance interpretation still awaits instructor confirmation. |
| D22–D23, D25–D26, E09–E10, D48–D49 | Amount bases, attribution, qualification and window endpoints were provisional. Block lifecycle and outward reason ordering had no dedicated records. | On 8 December Ahmed approved the internal Fraud baseline and assigned D48 to the fixed velocity block and D49 to reason precedence. Grading questions remain in the TA register. |

## AQ continuity

[Phase 1 AQ-01–AQ-16](../requirements.md#6-ai-questions-decisions--open-questions) remains the historical record. The table below carries forward its context and states what is now resolved within team scope.

| AQ | Phase 2 status | Preserved context and linked decision |
|---|---|---|
| AQ-01 | Accepted with implementation constraints | Prior brief did not prescribe fields. D14 supplies registration fields by team decision. Confirm graded auth scope. |
| AQ-02 | Team-approved proposal awaiting TA confirmation | D15 offers audited Admin verification. Approval workflow/evidence needs confirmation. |
| AQ-03 | Accepted with implementation constraints | D20/E08 specify deterministic mock outcomes and uncertainty. Limits and provider details remain open. |
| AQ-04 | Accepted with implementation constraints | Preserve internal auth and D14 phone lookup. D19 resolves who may create agent accounts by team decision. Credential lifecycle, demo provisioning and reset remain E02/E05 and the graded auth scope remains open. |
| AQ-05 | Blocked pending clarification | Inquiry failure must not initiate payment. D31 bounds attempts, E19 leaves the deadline open. |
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

## Corrections carried forward

Phase 1 PDFs, diagrams and the Phase 1 requirements pack remain historical for Fraud policy. The Phase 2 documents distinguish designed authentication from executable code, record qualifying attempts before later limit or financial rejection, replace wallet-only postings with counterparty accounts, separate mandatory delivery from retry policy, preserve Unknown holds and optional refund deferral, and record JPA, module ownership and migration coordination. The official Student Brief PDF remains outside the worktree. The Phase 2 matrix supersedes older traceability statements for Phase 2 only.
