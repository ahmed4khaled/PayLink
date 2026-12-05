# Prompt Log

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-11-22 | PayLink Team | DevOps - Git workflow | ChatGPT (GPT-6) | **Context:** We are working on the PayLink project with a shared GitHub repository and multiple team members. **Task:** Explain the correct workflow for each team member to upload their work. **Requirements:** Start from the latest `develop` branch; create a separate feature branch; commit and push changes to that branch; open a pull request into `develop`; avoid committing directly to the shared branch. **Output:** Give the commands in the correct order and briefly explain each command. | Provided the Git command sequence for updating `develop`, creating a feature branch, committing changes, pushing the branch, and opening a pull request. | Accepted: it gave the team a repeatable workflow that supports parallel work and controlled integration. |
| 2026-11-22 | PayLink Team | DevOps - CI/CD initial prompt | ChatGPT (GPT-6) | **Context:** PayLink is a Java project hosted on GitHub. **Task:** Help us set up CI/CD using GitHub Actions. **Requirements:** The workflow should validate the project automatically and help the team detect problems before merging changes. **Output:** Explain the required workflow and provide an implementation checklist. | Gave a general CI/CD explanation and a high-level workflow outline, but did not clearly distinguish the actual Phase 1 validation tasks from later deployment or release work. | Rejected: the answer was too broad for the current Phase 1 scope and could lead to implementing unnecessary deployment steps. |
| 2026-11-22 | PayLink Team | DevOps - CI/CD prompt refinement | ChatGPT (GPT-6) | **Context:** PayLink is being developed in a shared GitHub repository. We are completing the Phase 1 DevOps work, not deploying a production system. **Task:** Define the GitHub Actions validation workflow and the steps needed to verify it. **Requirements:** Keep the scope limited to Phase 1; explain when the workflow should run for pushes and pull requests; identify the build and test validation that should run; explain how to inspect workflow results and failure logs; do not add cloud deployment, production secrets, or publishing steps unless they are explicitly required by the project brief. **Output:** Give an implementation checklist and explain how to verify each item in GitHub Actions. | Refined the CI/CD plan around automated repository validation, pull-request checks, and inspecting workflow run results, while separating validation from deployment. | Accepted: the improved prompt defined the project stage and constraints, producing guidance that was relevant to the Phase 1 deliverable. |
| 2026-11-22 | PayLink Team | DevOps - pull request and integration | ChatGPT (GPT-6) | **Context:** Team members are working on separate feature branches in the PayLink repository. **Task:** Explain how to integrate completed work safely. **Requirements:** Explain what to review in a pull request, how to check the CI result, when to merge into `develop`, and how to update the local branch after the merge. **Output:** Provide a practical step-by-step checklist. | Explained how to review the changed files, confirm that required checks pass, merge the pull request, and pull the latest `develop` branch locally. | Accepted: it connected code review, automated validation, and branch synchronization in one practical integration process. |
| 2026-11-24 | PayLink Team | DevOps - Phase 1 validation initial prompt | ChatGPT (GPT-6) | **Context:** The PayLink Phase 1 DevOps validation pull request has been merged into `develop`. **Task:** Tell us what is still left to do. **Output:** List the remaining tasks. | Returned a broad list of possible DevOps activities, including items that might already have been completed or might belong to a later phase. | Rejected: it did not use the merged pull request and current repository state as evidence, so it was not precise enough to act on. |
| 2026-11-24 | PayLink Team | DevOps - Phase 1 validation prompt refinement | ChatGPT (GPT-6) | **Context:** In the PayLink GitHub repository, the pull request titled `build: complete phase 1 devops validation` (PR #8) has been merged into `develop`. **Task:** Identify what remains for the Phase 1 DevOps work. **Requirements:** Treat the merged PR as completed work, but do not assume that merging it automatically completes every project deliverable; separate confirmed completed items from items that still need team confirmation; identify the evidence needed in GitHub (workflow runs, pull requests, repository files, and branch state); do not invent missing repository configuration. **Output:** Give a concise remaining-work checklist and explain what evidence would mark each item complete. | Focused the review on the actual merged PR and distinguished completed validation work from remaining checks that depend on the repository and team deliverables. | Accepted: the refined prompt included concrete repository context and required evidence instead of an unsupported generic checklist. |
| 2026-11-25 | PayLink Team | DevOps - Git tag and release | ChatGPT (GPT-6) | **Context:** The PayLink team is completing Phase 1, and team members may still have pending work or pull requests. **Task:** Explain when the final Git tag should be created. **Requirements:** Consider whether all intended Phase 1 work has been merged, whether the required CI checks pass, and whether the team has agreed on the final release commit. Explain how to create and verify the tag in Git. **Output:** Give the prerequisites and the relevant Git commands. | Explained that the tag should identify the agreed, complete, and validated Phase 1 commit, rather than being created immediately after one individual pull request is merged. | Accepted: it clarified the relationship between integration, validation, team completion, and release tagging. |
| 2026-12-02 | PayLink Team | Phase 2 technical foundation | Codex (GPT-6.2) | [Original implementation prompt](#phase-2-technical-foundation-prompt) | Added build and test tooling, a test-only Flyway migration, exact-decimal money, draft contracts and schema, ADRs, and the decision register. Local Java 27 verification passed with five unit/web tests, two PostgreSQL integration tests, and zero Checkstyle violations. JaCoCo generated a report. | Ready for team review. Local tests verified the foundation. GitHub Actions still needs a run after an approved push. Production schema and business policies are awaiting review. |
| 2026-12-03 | PayLink Team | Phase 2 pre-merge JPA and team alignment | Codex (GPT-6.2-sol) | [Original revision prompt](#phase-2-pre-merge-revision-prompt) | Replaced the direct JDBC starter with JPA, retained Flyway, and added PostgreSQL mapping, rollback and lock tests. Consolidated team decisions, verified the Student Brief and tracked policy gaps. Local Maven verify passed 11 tests with zero skips and zero Checkstyle violations. The local CI guard passed for both IT suites and JAR fixture exclusion. The isolated Docker image and Compose startup passed, with HTTP 200 from Actuator, OpenAPI and Swagger UI and safe cleanup. | Corrected the initial MVC test setup after JPA repositories tried to start without Hibernate. Final revision awaits human review. |
| 2026-12-03 | PayLink Team | Phase 2 approved decision and design alignment | Codex (GPT-6.2-sol) | [Decision update, resumption and publication prompts](#phase-2-approved-decision-update-prompts) | Checked D19, D47, D21 and E17 against the official Student Brief. Aligned the register, contracts, logical schema, clarification and traceability records, and future test plan. | The requester approved the documentation alignment and authorized publication on 3 December 2026. Required teammate PR review remains pending. The ERD passed structural checks. PlantUML parser and render validation were unavailable. Business implementation and performance measurements remain future work. |
| 2026-12-05 | Ahmed | AH-003C shared Java contracts | OpenAI Codex (`gpt-6.2-sol`) | [Original implementation prompt](#ah-003c-shared-java-contracts-prompt) | Implemented eleven `0.1.0-review` contract files and seven JUnit test classes. Bound Fraud attempts to the locked payer, propagated trusted Wallet actor context, and separated safe receipt references from internal evidence. The targeted run passed 48 tests. Java 27 `clean verify` passed 53 Surefire and 6 PostgreSQL integration tests, including all 11 existing foundation invocations, with zero failures, errors, skips or Checkstyle violations. JaCoCo generated reports, and compiled dependency inspection found no module cycles or forbidden API dependencies. | Ahmed authorized implementation for review. Teammate and instructor approval of the declarations remains unverified. The tests cover structure rather than business behavior. Idempotency TDD, business adapters, ledger posting, schema and instructor-dependent policy remain open. |

---

## Prompt refinement examples

Two entries show how the prompts were improved after an insufficient first answer:

1. **CI/CD scope:** The initial request was broad. The refined prompt specified that the work was for Phase 1 validation, distinguished CI from deployment, and requested concrete verification steps.
2. **Remaining DevOps work:** The initial answer was too generic. The refined prompt supplied the merged PR title and number, asked the AI to separate completed work from pending checks, and required repository evidence.

**Note:** AI responses were used as implementation guidance. The actual GitHub repository, pull-request history, workflow runs, and the team's agreed Phase 1 scope are the sources of truth.

## Phase 2 technical foundation prompt

<details>
<summary>Original prompt, 2 December 2026</summary>

```text
# PayLink Phase 2 — Technical Foundation Implementation

## 1. Context

Phase 1 of PayLink has been completed and tagged as `phase-1`.

The repository audit and Stage 0 implementation blueprint have already been prepared.

The existing technology stack is:

- Java 27
- Spring Boot 4.2.0
- Maven Wrapper
- Spring JDBC
- PostgreSQL 17
- Docker and Docker Compose
- GitHub Actions
- Checkstyle
- JUnit

The project currently contains the Phase 1 requirements, design documentation, diagrams, and DevOps foundation, but the business modules have not yet been implemented.

We are a team of three developers preparing to implement Phase 2 in parallel.

## 2. Objective

Implement a minimal, maintainable, and verified technical foundation for Phase 2.

The foundation must prepare the project for parallel module development without prematurely implementing business functionality or finalizing unapproved business decisions.

## 3. Repository Safety and Git Workflow

- Inspect the current branch, working tree, local branches, remote branches, tags, and Git worktrees.
- Check for uncommitted changes.
- Fetch the latest remote references.
- Verify that the Phase 1 submission tag remains unchanged.
- Create `feature/phase2-foundation` from the latest `origin/develop`.
- Do not overwrite existing work.
- Do not modify `main` or `develop` directly.
- Stop and report any unsafe Git condition.
- Do not commit or push without explicit approval.

## 4. Review Existing Project Documentation

Review:

- `docs/requirements.md`
- `docs/design/architecture.md`
- `docs/design/modules.md`
- `docs/design/design-patterns.md`
- `docs/design/traceability.md`
- All existing PlantUML diagrams
- `docs/prompt-log.md`
- `pom.xml`
- `Dockerfile`
- `docker-compose.yml`
- `.github/workflows/ci.yml`
- `README.md`

Preserve approved Phase 1 decisions.

Identify inconsistencies, unresolved requirements, and decisions requiring team approval.

Do not silently change the requirements.

## 5. Baseline Verification

Before implementing changes:

- Check the installed Java version.
- Check Maven Wrapper availability.
- Run the existing Maven verification command.
- Check Docker availability and daemon status.
- Validate Docker Compose configuration.
- Inspect existing tests and Checkstyle configuration.

Record actual results.

If a command cannot be executed, report the reason instead of claiming success.

## 6. Dependency Setup

Inspect the current POM and verify compatibility before adding dependencies.

Prepare:

- Flyway and PostgreSQL migration support.
- Testcontainers with PostgreSQL and JUnit.
- JaCoCo coverage reporting.
- Spring Validation.
- Springdoc OpenAPI and Swagger UI.

Requirements:

- Prefer Spring Boot-managed dependency versions where available.
- Verify compatibility with Java 27 and Spring Boot 4.2.0.
- Preserve Spring JDBC.
- Do not introduce JPA or Hibernate.
- Do not upgrade Java or Spring Boot without approval.
- Do not introduce RabbitMQ yet.
- Do not introduce unnecessary dependencies.
- Generate coverage reports but do not enforce the final coverage threshold before meaningful business code exists.

## 7. Architecture and Package Structure

Preserve the layered modular monolith architecture and the existing root package:

`com.paylink.paylink`

Prepare a module structure proposal covering:

- shared
- accounts
- auth
- wallet
- catalog
- payments
- integration
- fees
- fraud
- notifications
- reconciliation
- audit
- support

Use consistent internal package conventions:

- api
- domain
- application
- infrastructure
- web

Document:

- Module responsibilities.
- Allowed dependencies.
- Public interfaces.
- Data ownership.
- Transaction boundaries.
- Rules preventing direct access to another module's repositories.

Do not create unnecessary empty classes or implement complete business modules.

## 8. Shared Types and Contracts

Prepare the minimum shared types required for parallel development.

Propose:

- Money value object using BigDecimal.
- Typed identifiers where justified.
- Currency representation.
- Actor context.
- Common API error conventions.

Implement only shared behavior supported by approved requirements.

Treat monetary rounding, identity rules, and other unresolved policies as proposals until approved.

Prepare draft interface contracts for:

- AccountPort
- WalletPort
- CatalogPort
- FeePort
- FraudPort
- BillerAdapter
- PaymentUseCases
- AuditPort

For each contract, document:

- Owner module.
- Method signatures.
- Input and output types.
- Error behavior.
- Transaction requirements.
- Expected idempotency behavior.
- Dependencies.

Do not freeze unapproved business contracts.

## 9. Database Foundation

Configure Flyway migration support.

Review the existing logical ERD and the proposed ledger corrections.

Prepare a physical schema proposal covering:

- Accounts.
- Wallets.
- Ledger accounts.
- Ledger entries.
- Financial movements.
- Audit records.

Document:

- Primary and foreign keys.
- Unique constraints.
- Monetary precision.
- Append-only ledger rules.
- Wallet locking strategy.
- Transaction boundaries.
- Migration ownership and version allocation.

Do not implement the complete 29-table ERD.

Do not apply unapproved business schema decisions.

If approval is missing, use an isolated technical migration fixture to verify Flyway without finalizing the production schema.

## 10. Testing Foundation

Prepare:

- Unit testing conventions.
- PostgreSQL integration testing infrastructure.
- Testcontainers configuration.
- Migration smoke tests.
- JaCoCo reports.
- Maven unit and integration test execution.

Verify:

- PostgreSQL starts successfully.
- Flyway executes migrations.
- Repeated startup does not reapply completed migrations.
- Integration tests execute against real PostgreSQL.
- Required tests cannot silently pass when skipped.

Document the TDD workflow and how the team will preserve Red, Green, and Refactor commits.

## 11. Architecture Decision Records

Create:

- `docs/adr/ADR-001-architecture-style.md`
- `docs/adr/ADR-002-module-communication.md`
- `docs/adr/ADR-003-data-ownership-and-ledger.md`

Each ADR must contain:

- Context.
- Problem.
- At least two alternatives.
- Advantages and disadvantages.
- Proposed or accepted decision.
- Consequences.
- Approval status.

Do not mark unresolved decisions as accepted.

Create `docs/phase2/team-decisions.md` containing a decision register for all unresolved business and technical decisions.

Include recommended options, affected modules, decision owners, and whether instructor approval is needed.

## 12. CI and Documentation

Update the existing CI pipeline to support the new foundation.

Preserve:

- Build validation.
- Checkstyle.
- Existing tests.
- Phase 1 tag support.

Add:

- PostgreSQL integration test execution.
- Coverage report generation.
- Useful test artifacts.

Do not modify remote GitHub rulesets without approval.

Update README with setup and testing instructions.

Update the prompt log with the actual prompt, result, and an honest verdict.

## 13. Scope Exclusions

Do not implement complete:

- Accounts or authentication workflows.
- Wallet business operations.
- Payment processing.
- Fraud rules.
- Fee strategies.
- Biller adapters.
- Mock biller servers.
- Notifications.
- Reconciliation.
- RabbitMQ.
- ElectroCo V2.
- Frontend.
- Optional NetCo integration.
- Optional completed-payment refunds.

## 14. Final Validation

Run all applicable verification commands.

Inspect the final Git diff.

Check for:

- Unrelated changes.
- Secrets.
- Generated artifacts.
- Dependency conflicts.
- Accidental changes to Phase 1 deliverables.
- Unapproved business decisions.

## 15. Required Final Report

Provide a detailed report containing:

1. Initial repository status.
2. Baseline verification results.
3. Files created and modified.
4. Dependencies added and compatibility evidence.
5. Proposed package structure.
6. Shared types and draft interfaces.
7. Database and migration status.
8. Architecture decisions and their approval status.
9. Tests added and actual results.
10. CI changes.
11. Decisions requiring team approval.
12. Remaining blockers and risks.
13. Exact commands executed.
14. Suggested commit message.
15. Suggested pull request description.
16. Tasks each developer can begin after foundation approval.

Distinguish clearly between:

- Implemented.
- Verified.
- Proposed.
- Blocked.
- Not started.

Do not commit, push, merge, deploy, or create tags until I review the changes and explicitly approve them.
```

</details>

## Phase 2 pre-merge revision prompt

<details>
<summary>Original prompt, 3 December 2026</summary>

````text
# PayLink Phase 2 — Pre-Merge Foundation Revision and Final Team Alignment

## 1. Objective

Act as the senior software architect, Java backend engineer, database engineer, and technical reviewer for PayLink.

Revise the existing Phase 2 technical foundation before merging PR #13.

The team has finalized its primary architectural and technical decisions after the foundation PR was created. The existing foundation must therefore be aligned with those decisions before it becomes the shared development baseline.

The objectives are:

- Replace Spring JDBC as the primary persistence approach with Spring Data JPA/Hibernate.
- Consolidate the final team decisions.
- Preserve unresolved business questions.
- Align architecture, database design, module contracts, and team responsibilities.
- Verify compatibility with the official Student Brief.
- Prepare a reliable foundation for parallel development.
- Validate all changes locally before updating the existing pull request.

This is a foundation revision and team alignment task, not a business-feature implementation task.

## 2. Repository Context

Repository: `ahmed4khaled/PayLink`

Existing foundation branch:

`feature/phase2-foundation`

Existing pull request:

https://github.com/ahmed4khaled/PayLink/pull/13

Previously reported foundation commit:

`e64d9ad3037e4b0a9633aebc75668f753930b100`

Previously successful hosted CI:

https://github.com/ahmed4khaled/PayLink/actions/runs/46940708594

Protected Phase 1 tag:

`phase-1`

Previously reported Phase 1 commit:

`46eacf7d9bb517a95a12508c7b5764c667c27faa`

Team members:

- Ahmed Khaled
- Sama Sayed
- Basmala Ahmed

The team has reported approval of the final technical direction on December 3, 2026.

Instructor clarifications remain pending.

Treat previously reported repository information as context, not verified current state.

## 3. Mandatory Git Inspection and Safety

Before modifying any files:

1. Inspect the current branch.
2. Inspect the working tree.
3. Fetch remote references.
4. Verify the current status of PR #13.
5. Verify its source branch and target branch.
6. Inspect the latest `origin/develop`.
7. Verify the existing foundation commit and any subsequent commits.
8. Verify the local and remote Phase 1 tag.
9. Check whether any unrelated local changes exist.
10. Review whether the foundation branch has conflicts with develop.

If PR #13 is open and its source branch is `feature/phase2-foundation`, continue on that existing branch.

Do not create a separate Team Alignment branch in this situation.

If PR #13 has already been merged, closed, or replaced, stop and report the actual state before selecting another workflow.

Do not discard local changes.

Do not use destructive reset, clean, force-push, history rewriting, or branch deletion.

Do not commit directly to main or develop.

Do not modify the Phase 1 tag.

Do not commit, push, merge, publish another PR, or change repository settings without explicit authorization.

Keep all changes local for human review.

## 4. Official Requirements Review

Locate and inspect:

`PayLink Year Work Project - Student Brief.pdf`

Treat the official Student Brief as the primary requirements authority.

Also inspect:

- `docs/requirements.md`
- Existing requirements artifacts.
- Existing design documents and diagrams.
- `docs/phase2/team-decisions.md`
- `docs/phase2/module-contracts.md`
- `docs/phase2/database-foundation.md`
- Existing ADRs.
- `docs/prompt-log.md`
- README.
- `pom.xml`
- Application configuration.
- Dockerfile.
- Docker Compose.
- `.env.example`
- GitHub Actions workflows.
- Existing Java source and tests.

If the official Student Brief is unavailable, report the missing source and request it.

Do not claim complete requirements compliance without reviewing the official source.

Non-source-dependent technical inspection may continue, but do not finalize source-dependent decisions without the document.

Create a traceable compliance matrix containing:

- Official requirement or deliverable.
- Source section and page.
- Relevant team decision.
- Compliance status.
- Implementation status.
- Responsible owner.
- Remaining clarification or evidence.

Do not invent requirement identifiers, quotations, page numbers, or instructor approvals.

## 5. Decision Consolidation Rules

Preserve existing AQ identifiers and historical decisions.

Merge the D01–D46 decisions and confirmed additional E decisions into the existing decision register.

Cross-reference related identifiers instead of creating contradictory duplicate decisions.

Use these statuses:

- Accepted.
- Accepted with implementation constraints.
- Team-approved proposal awaiting TA confirmation.
- Deferred.
- Blocked pending clarification.
- Superseded.
- Proposed.

Apply the following authority order:

1. Official mandatory Student Brief requirements.
2. Documented instructor clarifications.
3. Previously resolved compatible business decisions.
4. Latest team-approved decisions.
5. Existing architectural recommendations.
6. New implementation proposals.

Team approval does not imply instructor approval.

Do not silently resolve conflicting or ambiguous requirements.

## 6. Final Team Decisions — D01–D46

### Architecture

D01 — Initial layered modular monolith followed by documented architecture evolution.

D02 — Package by feature with meaningful internal layers: api, domain, application, infrastructure, and web where appropriate.

D03 — Java interfaces for synchronous internal communication and events for appropriate asynchronous workflows. HTTP for external integrations and public APIs.

D04 — RabbitMQ, transactional outbox, and idempotent consumers for Notifications and Reconciliation. The initial proposal keeps consumers within the same deployable Spring Boot application. Independent deployment requirements remain subject to TA clarification.

### Database

D05 — Shared PostgreSQL database with explicit module-owned tables. No unauthorized cross-module writes.

D06 — Final primary persistence technology: Spring Data JPA/Hibernate.

This supersedes the previous Spring JDBC decision.

Do not adopt a hybrid persistence architecture by default.

Additional direct JDBC or native SQL persistence exceptions require separate justification and approval.

Flyway SQL migrations remain mandatory for schema management.

D07 — Incremental production schema migrations aligned with feature development.

D08 — Ahmed coordinates migration versions, ordering, and dependencies. Each developer writes migrations for their owned modules. Sama verifies migrations through CI.

### Financial System

D09 — Append-only, balanced double-entry operational ledger with appropriate counterparty accounts.

D10 — BigDecimal, EGP, NUMERIC(18,2), and HALF_UP rounding for calculated monetary results. Reject invalid externally supplied monetary precision. No floating-point money.

D11 — Hold principal plus service fee. Preserve AQ-13.

D12 — PostgreSQL row locking and transactions, implemented through appropriate JPA pessimistic locking and deterministic lock ordering.

D13 — Agent commission equals 40% of the service fee and is credited exactly once upon successful payment completion within the appropriate financial transaction.

### Accounts and Security

D14 — Registration using full name, phone number, and password. Phone number is the login identifier. Use normalized unique phone numbers and separate internal identifiers.

D15 — Audited mock account verification approved by an authorized Admin. Instructor confirmation pending.

D16 — Spring Security with database-backed sessions and internal authentication.

D17 — Argon2id password hashing, with BCrypt as a compatibility fallback.

D18 — Role-based authorization, resource ownership checks, and explicit agent authority.

D19 — Agent-assisted payment funding and authorization are blocked pending TA clarification. Do not implement customer-funded or agent-funded behavior without approval.

D20 — Mock HTTP card provider supporting success, decline, and timeout, using deterministic test tokens and stable merchant references.

### Payments and Fraud

D21 — Unique customer/idempotency-key combination with a canonical request fingerprint. Identical replays must not duplicate payments or financial movements. Changed intent using the same key must produce a conflict.

D22 — Team-approved proposal: daily payment limits include principal and service fee. TA confirmation pending.

D23 — Team-approved proposal: count held, SentToBiller, Unknown, and Completed payments toward daily exposure. Release reserved exposure after confirmed failure and financial release. TA confirmation pending.

D24 — Africa/Cairo business timezone, UTC timestamp storage.

D25 — Team-approved proposal: single-payment minimum and maximum apply to principal only. TA confirmation pending.

D26 — Rolling 60-second velocity window, counting distinct attempts including rejected attempts and excluding identical idempotent replays. Block on the sixth qualifying attempt for 10 minutes. Exact interpretation remains subject to TA confirmation.

D27 — Reject new payments for blocked accounts while allowing admitted payments to reach a valid outcome.

D28 — Preserve funds for Unknown payments. Status inquiry offsets are +1, +5, and +15 minutes from initial entry into Unknown according to the existing approved interpretation. Preserve AQ-08 and AQ-15. No automatic payment resubmission or refund. Instructor confirmation of retry timing remains pending.

D29 — Mandatory financial release/refund after confirmed failure. Optional completed-payment refunds remain deferred.

### Biller Integration and Reconciliation

D30 — Server-side payment quote with configurable five-minute validity and reconfirmation when applicable payment information changes.

D31 — One bounded bill inquiry attempt followed by explicit client retry. Exact timeout remains open. No financial hold during inquiry.

D32 — Three independent HTTP mock biller services in Docker Compose: ElectroCo, AquaCo, and TopUpNet.

D33 — Proposed callback verification using HMAC-SHA256, timestamps, and stable provider event identifiers. Secrets remain outside source code. Final mock callback contract requires verification.

D34 — Callback deduplication using provider/event identity, payload fingerprint, duplicate acknowledgment, and audit records. No duplicate financial movements.

D35 — Daily reconciliation at 02:00 Cairo time plus authorized manual triggering. Configurable schedule.

D36 — Discrepancy reports and manual review. Do not blindly modify financial records. Distinguish failed-payment discrepancies from definitive evidence resolving Unknown payments.

D37 — Implement ElectroCo V1, preserve a reproducible baseline, implement V2 within the integration boundary, and prove unrelated modules remain unchanged.

### Notifications

D38 — Superseded by E01. Support SMS, Email, and Push, with SMS and Push for successful and failed payment outcomes. Verify mandatory channel scope against the Student Brief.

D39 — Team-approved proposal: one initial attempt plus three retries for each supported notification channel. Record Undelivered after exhaustion. Notification failure must not roll back payment completion. Instructor confirmation pending.

### API and Frontend

D40 — REST under `/api/v1`, OpenAPI documentation, consistent error DTOs, validation, authorization, and explicit money representation.

D41 — Simple HTML, CSS, and JavaScript without a frontend framework.

### Development and DevOps

D42 — Feature branches, reviewed PRs, successful CI, integration through develop, and approved releases through main. Required status checks are the intended policy.

D43 — Merge commits preserving genuine development and TDD history.

D44 — Internal coverage target of 80%, while satisfying the official domain coverage requirement.

Three TDD features:

- Ahmed: Payment Idempotency.
- Sama: Wallet Concurrency.
- Basmala: Fee Calculation.

D45 — Automated local deployment using GitHub Actions self-hosted runner and Docker Compose. Deployment from approved main after successful CI, health checks, version identification, and documented rollback.

D46 — ChatGPT planning, Codex implementation, automated tests, human review, and reviewed PRs. Preserve actual AI evidence and attribution.

## 7. Confirmed Additional Decisions

E01 — Support SMS, Email, and Push, with SMS and Push on successful and failed payments.

E08 — Do not credit a wallet after an uncertain card top-up until success is confirmed. Query using the same merchant reference. Prevent duplicate charges and duplicate wallet credits.

E10 — Rolling 60-second velocity window, including distinct rejected attempts and excluding idempotent replays. Retain pending instructor clarification.

E15 — Ahmed owns the shared Audit Module. Every developer records audit events for their owned modules.

E16 — Configuration and support ownership:

- Ahmed: payment limits, payment search, and payment-related support.
- Sama: authentication, account blocking, and account-related support.
- Basmala: biller catalog, fees, promotions, and reconciliation-related operations.

E20 — Flyway-managed schema, Hibernate validation, transactions, pessimistic locking, and real PostgreSQL integration tests.

E21 — User-reported approval by Ahmed, Sama, and Basmala dated December 3, 2026.

Do not invent signatures or independent approval evidence.

### Provisional and Deferred Decisions

Preserve these previously discussed selections without silently marking them as final:

- E02: secure demo provisioning of privileged accounts.
- E03: eight-hour maximum session lifetime and 30-minute inactivity timeout.
- E04: concurrent sessions policy deferred.
- E05: password reset policy deferred.
- E06: five failed login attempts followed by a configurable 15-minute login restriction.
- E07: earlier customer-funded preference superseded by final D19 deferral.
- E09: daily exposure attributed to payment admission date.
- E11: promotion start inclusive, end exclusive, and prevention of conflicting overlaps.

The following remain open:

- E12: lost TopUpNet callback handling.
- E13: definitive settlement evidence.
- E14: settlement import idempotency.
- E17: performance measurement methodology.
- E18: frontend ownership.
- E19: exact inquiry timeout.

## 8. Preserve Previous AQ Decisions

Review every existing AQ entry.

Preserve:

- AQ-08: Unknown payments are not automatically refunded.
- AQ-13: hold principal plus fee.
- AQ-15: previously approved status inquiry offsets.
- AQ-14: approved distinct-attempt interpretation, with unresolved daily exposure and velocity details clearly identified.
- AQ-04: internal authentication direction.
- AQ-07: optional completed-payment refunds deferred.
- AQ-12: historical conditional support approval proposal, applicable only if optional completed refunds are activated.

Preserve unresolved AQ entries and their original context.

Do not delete ambiguities simply because a related D or E decision exists.

## 9. Instructor Clarification Register

The team has prepared clarification questions for the TAs. No instructor response has been supplied.

Track:

- Agent-assisted payment funding and authorization.
- Applicable account for agent payment limits and velocity.
- Daily limit inclusion of fees.
- Pending payment exposure.
- Release of exposure after confirmed failure.
- Single-payment limit inclusion of fees.
- Rejected attempts in velocity calculations.
- Exact rolling-window boundaries.
- Unknown inquiry interval semantics.
- Lost TopUpNet callback handling.
- Mandatory notification channels.
- Notification retry scope and attempt counting.
- Whether broker-backed consumers require independent deployment.
- Mock account verification and authentication scope.
- Throughput measurement methodology.
- Other unresolved AQ items.

For each question record:

- Related requirement and decision identifiers.
- Current team proposal.
- Owner.
- Affected modules.
- Blocking or non-blocking status.
- Instructor response: Pending.
- Evidence.
- Resolution when available.

Do not implement agent-assisted payment until its funding and authorization model is approved.

Do not block unrelated customer payment development.

## 10. Revise the Foundation to Spring Data JPA/Hibernate

Inspect the actual existing Maven dependencies and Spring Boot version.

Preserve the current Java, Spring Boot, PostgreSQL, and Maven versions unless a verified incompatibility requires a change.

Add the compatible Spring Data JPA dependency using managed versions where appropriate.

Review the existing Spring JDBC dependency.

Do not remove database infrastructure blindly, because JPA and Flyway may require JDBC-related components.

Do not retain a competing direct JDBC repository architecture as the default.

Preserve:

- PostgreSQL driver.
- Flyway.
- Jakarta Validation.
- JUnit.
- Testcontainers.
- Maven Failsafe.
- JaCoCo.
- Checkstyle.
- Springdoc OpenAPI.
- Swagger UI.
- Actuator.

### Hibernate Configuration

Flyway must remain the sole schema-management authority.

Do not enable automatic schema creation or modification through:

- `ddl-auto=create`
- `ddl-auto=create-drop`
- `ddl-auto=update`

Use Hibernate schema validation when mapped entities and their corresponding migrations exist.

Handle the current foundation without production business tables safely.

Disable Open Session in View where appropriate.

Explain the selected configuration.

### JPA Architecture

Keep persistence entities and repositories within their owning module.

Do not expose JPA entities through REST APIs or cross-module contracts.

Do not expose repositories as cross-module service interfaces.

Avoid uncontrolled cross-module entity associations, lazy loading, cascading deletes, and implicit financial mutations.

Use explicit domain/persistence mapping where justified.

### Financial Safety

Document:

- Application-service transaction boundaries.
- JPA pessimistic locking.
- Deterministic lock ordering.
- Balance validation after lock acquisition.
- Persistence-context and flush behavior.
- Append-only ledger enforcement.
- Balanced financial postings.
- Database uniqueness constraints.
- Idempotent financial movements.
- Atomic capture and release.
- Exactly-once commission credit.
- Transaction rollback.

Never hold financial database locks while waiting for external HTTP responses.

Do not assume ORM annotations alone guarantee financial integrity.

## 11. Add Meaningful JPA Foundation Tests

Preserve the existing Money tests, application smoke tests, and PostgreSQL migration tests.

Add minimal JPA integration tests using real PostgreSQL through Testcontainers.

Use test-only entities and migration fixtures where necessary.

Verify:

- JPA and Hibernate initialization.
- Flyway migration compatibility.
- Schema validation.
- Persistence and retrieval.
- Transaction rollback.
- Pessimistic locking behavior.
- Required test execution.
- Exclusion of test fixtures and test entities from the production artifact.

For locking tests, use genuinely independent transactions and bounded synchronization.

Avoid tests that appear concurrent but execute within one transaction.

Do not create speculative production business entities.

Do not claim the future wallet and ledger concurrency requirements are fully satisfied by foundation tests.

Do not inflate coverage artificially.

## 12. Update Module Contracts

Revise `docs/phase2/module-contracts.md`.

Define or refine boundaries for:

- Accounts.
- Authentication.
- Wallet and Ledger.
- Catalog.
- Fees and Commissions.
- Payments.
- Fraud.
- Biller Integration.
- Notifications.
- Reconciliation.
- Audit.
- Configuration.
- Support.

For each module document:

- Owner.
- Purpose.
- Responsibilities.
- Owned tables.
- Public interfaces.
- Input/output DTOs.
- Dependencies.
- Allowed dependency direction.
- Transaction ownership.
- Events.
- Error behavior.
- Authorization boundaries.
- Required tests.
- Related requirements.
- Open decisions.

Review existing proposed ports, including AccountPort, WalletPort, CatalogPort, FeePort, FraudPort, BillerAdapter, PaymentUseCases, NotificationUseCases, ReconciliationUseCases, AuditPort, and LimitConfigPort.

Resolve contradictory contracts and circular dependencies.

Do not implement empty interfaces merely to make the architecture appear complete.

Finalize only the contracts supported by approved decisions.

Clearly mark unresolved contract portions.

## 13. Update Database Foundation and Phase 2 ERD

Revise `docs/phase2/database-foundation.md` and the relevant Phase 2 database diagrams.

Review the existing logical database design.

Document:

- Module-owned tables.
- Primary and foreign keys.
- Unique constraints.
- Financial precision.
- Currency representation.
- Status constraints.
- Ledger account types.
- Financial movement identities.
- Balanced posting constraints.
- Append-only enforcement.
- Payment idempotency.
- Payment status history.
- Callback deduplication.
- Outbox records.
- Notification delivery records.
- Settlement imports.
- Reconciliation discrepancies.
- Audit records.
- Configuration ownership.
- Transaction boundaries.
- Locking.
- Indexes.
- Migration dependencies.

Correct the previously identified limitation of wallet-only ledger entries.

Model appropriate counterparties, including available funds, held funds, clearing accounts, biller payable, and fee income.

Document the proposed database-level enforcement mechanisms.

Preserve the distinction between a logical design and implemented production schema.

Ahmed coordinates migration versions.

Each developer implements production migrations for their owned modules during feature development.

Do not create all production tables during this foundation revision.

## 14. Final Team Responsibilities

### Ahmed — Architecture, Payments and CD

- Payment Processing.
- Payment Lifecycle and State Machine.
- Payment Idempotency.
- Payment orchestration.
- Fraud Checks.
- Daily and single-payment limits.
- Velocity Rule.
- Unknown handling and inquiry orchestration.
- Notifications.
- Shared Audit Module.
- Payment search and related support.
- Limits configuration.
- Architecture and ADR coordination.
- Module integration.
- RabbitMQ and architecture evolution coordination.
- Flyway migration-number coordination.
- Dockerfiles and Docker Compose.
- Docker image-build configuration.
- Self-hosted runner and automated local deployment.
- Health checks.
- Rollback.
- Release coordination.
- Local versus cloud deployment comparison.

### Sama — Accounts, Financial Backend and CI

- Accounts and registration.
- Verification.
- Authentication and authorization.
- Sessions.
- Account blocking.
- Wallets.
- Ledger.
- Card and agent cash top-ups.
- Available and held funds.
- Hold, capture, and release.
- Commission credit.
- Financial transaction integrity.
- Wallet concurrency.
- Account-related support.
- Migrations for owned modules.
- CI workflow.
- Maven build verification.
- Checkstyle.
- Test infrastructure.
- Testcontainers.
- JaCoCo.
- Coverage gates.
- CI reports and artifacts.
- Migration verification.

### Basmala — Product, Integration and Reconciliation

- Requirements and acceptance criteria.
- Requirements traceability.
- Business clarification coordination.
- Biller Catalog.
- Biller service metadata.
- Fee and commission calculation.
- Promotions.
- Biller and fee configuration.
- Integration contracts.
- ElectroCo V1.
- AquaCo.
- TopUpNet.
- Mock biller services.
- Callback verification and deduplication.
- Reconciliation.
- Settlement imports and matching.
- Discrepancy reports.
- Reconciliation-related support.
- ElectroCo V2.
- Migrations for owned modules.

### Shared Responsibilities

Every developer owns their feature tests, relevant documentation, AI evidence, pattern evidence, code understanding, PR review, integration cooperation, and final demonstration contributions.

Do not assign all testing work to Sama.

Do not assign all database migrations to Ahmed.

### Mandatory Role Rotation Review

Inspect the official Student Brief's role-rotation requirements.

Distinguish formal project leadership roles from technical module ownership.

Review actual Phase 1 role assignments using available evidence.

Check whether the current Phase 2 leadership assignments satisfy the required rotation.

If a conflict exists, propose a compliant leadership rotation without unnecessarily changing technical module ownership.

Do not assign a new formal leadership role without team approval.

Report this as a separate decision if necessary.

## 15. Update ADRs

Review and update the existing architecture decision records.

Cover:

- Initial architecture style.
- Module communication and future broker-backed evolution.
- Database ownership and financial integrity.
- JPA persistence selection.
- Deployment direction where appropriate.

Each ADR must contain:

- Context.
- Decision.
- Status.
- At least two relevant alternatives where required.
- Trade-offs.
- Consequences.
- Requirements references.
- Pending clarifications.
- Date.
- Approval evidence.

Compare JDBC and JPA honestly.

Do not claim ORM is automatically faster or safer.

Preserve historical decisions and record superseded choices.

## 16. Requirements and Design Consistency

Review known inconsistencies:

- Authentication described as implemented when only designed.
- Velocity attempt recording and short-circuit ordering.
- Wallet-only ledger entries.
- Missing financial counterparty accounts.
- Notification channel and retry scope.
- Unknown payment handling.
- Agent-assisted funding.
- Optional completed-payment refunds.
- Traceability and prompt-log references.
- JPA replacing JDBC.
- Module ownership.
- Migration coordination.
- Audit ownership.
- Configuration and support ownership.

Preserve submitted Phase 1 artifacts.

Use clearly versioned Phase 2 documents or revisions.

Do not rewrite historical Phase 1 deliverables silently.

Do not describe planned features as implemented.

## 17. Official Deliverable Coverage

Verify and track all official Phase 2 requirements, including the following expected items:

- Working payment system.
- Required business modules.
- Three mandatory mock billers.
- Required relational table count.
- Required REST endpoint count.
- OpenAPI documentation.
- Simple user interface.
- Eight automated hard cases.
- Three genuinely TDD-developed features.
- Official domain coverage threshold.
- At least five required design patterns and their evidence.
- Before/after pattern refactoring evidence.
- AI refactoring prompts and critique.
- Required architecture decision records.
- Architecture quality-attribute analysis.
- Notifications and Reconciliation architecture evolution.
- ElectroCo V2 integration-only changes.
- Dockerfiles for runnable components.
- Full-stack Docker Compose.
- CI on every required push.
- Build, lint, tests, coverage, and Docker image builds.
- Automated local deployment from main.
- Health checks and rollback.
- Local deployment versus two cloud alternatives.
- Required performance testing.
- Financial audit requirements.
- AI prompt-log requirements.
- Rejected or corrected AI suggestions.
- README execution instructions.
- Final report.
- Demonstration video.
- Role rotation.
- Final release tag.
- Individual discussion preparation.

Verify exact counts, wording, deadlines, and grading criteria against the official source.

Do not treat this expected checklist as a substitute for the Student Brief.

Create a deliverable traceability matrix with owners, planned milestones, required evidence, and current status.

## 18. Prepare the Parallel Development Roadmap

Create or revise a practical roadmap with:

- Task ID.
- Owner.
- Objective.
- Dependencies.
- Required decisions.
- Expected files.
- Acceptance criteria.
- Tests.
- Recommended branch.
- Relative effort.
- Integration milestone.
- Grading traceability.

Use these milestones:

### A — Revised Foundation

Complete this task, review the changes, update PR #13, pass hosted CI, obtain fresh teammate approval, and merge into develop.

### B — Team Onboarding

All members pull the merged foundation, configure their environments, run Docker Compose, verify health and OpenAPI, and execute Maven verification.

### C — Parallel Core Development

Ahmed: payment domain, lifecycle, idempotency, fraud contracts, and audit.

Sama: accounts, authentication, wallet, ledger, financial transactions, and CI.

Basmala: catalog, fees, promotions, ElectroCo V1, and requirements clarification.

### D — First End-to-End Payment

Integrate customer registration, authentication, wallet funding, inquiry, fee calculation, hold, external submission, completion, capture, idempotency, and confirmed failure release.

### E — Remaining Features

AquaCo, TopUpNet, Unknown handling, notifications, reconciliation, support, and administrative operations.

Agent-assisted payment only after clarification.

### F — Architecture Evolution

Preserve the initial working architecture baseline, introduce RabbitMQ and outbox, implement idempotent consumers, and demonstrate Notifications and Reconciliation event-driven workflows.

### G — ElectroCo V2

Preserve V1 evidence, implement V2 integration changes, and prove unrelated modules remain unchanged.

### H — Final Quality and Delivery

Complete hard cases, TDD evidence, pattern evidence, coverage, performance testing, frontend, deployment, rollback, cloud comparison, report, video, prompt log, and release.

Identify tasks that can proceed independently and tasks that require cross-module contracts.

Do not claim unresolved requirements are ready for implementation.

## 19. CI and Docker Compatibility

Preserve the existing working CI workflow and its triggers.

Review compatibility with the JPA changes.

Preserve:

- Maven build.
- Checkstyle.
- Unit tests.
- Integration tests.
- PostgreSQL Testcontainers.
- JaCoCo reports.
- Verification artifacts.
- Existing test execution guards.

Update guards if new required foundation tests make this necessary.

Do not weaken tests or skip required verification.

Do not enable a misleading business coverage gate before meaningful business code exists.

Document the future Docker image-build and deployment requirements.

Do not implement the full deployment pipeline or register the self-hosted runner in this task.

## 20. README and Prompt Log

Update README to reflect the approved persistence technology and actual foundation behavior.

Document:

- JPA/Hibernate.
- Flyway schema management.
- Current startup instructions.
- Test execution.
- Integration test prerequisites.
- Coverage reports.
- Current foundation limitations.

Update `docs/prompt-log.md` using the existing format.

Record the actual prompt, tool, known model, date, changes, validation results, and human review status.

Do not fabricate rejected suggestions or completed reviews.

Mark this revision as awaiting human review.

## 21. Local Validation

Run the appropriate Maven Wrapper command:

Windows:

`.\mvnw.cmd -B clean verify`

Linux/macOS:

`./mvnw -B clean verify`

Verify:

- Dependency resolution.
- Compilation.
- Checkstyle.
- Unit tests.
- PostgreSQL integration tests.
- JPA integration tests.
- Flyway compatibility.
- Hibernate validation.
- JaCoCo reports.
- Required tests are not skipped.
- Production artifact excludes test fixtures.
- Docker image build.
- Docker Compose configuration.
- Application startup.
- Actuator health endpoint.
- OpenAPI endpoint.
- Swagger UI.

Use an isolated Compose project and non-conflicting ports if an existing stack is running.

Do not stop unrelated containers.

Do not delete existing volumes.

Do not run `docker compose down -v`.

Do not expose secrets.

Report actual command results, exit codes, test counts, and report locations.

Distinguish executed validation from configuration inspection.

## 22. Final Diff and Safety Review

Before returning the report:

- Review every changed file.
- Review tracked and untracked changes.
- Check for accidental generated artifacts.
- Check for secrets without exposing their contents.
- Check for unrelated modifications.
- Verify historical Phase 1 artifacts.
- Verify the Phase 1 tag remains unchanged.
- Verify the working branch.
- Confirm no unauthorized Git publication occurred.
- Confirm no unresolved business feature was implemented.
- Confirm no speculative production schema was created.

## 23. Explicit Scope Restrictions

Allowed:

- JPA foundation revision.
- Minimal foundation tests.
- Decision consolidation.
- Architecture documentation.
- Database design.
- Module contract alignment.
- ADR updates.
- Requirements consistency review.
- Roadmap and ownership updates.
- CI compatibility fixes.
- README and prompt-log updates.

Not allowed:

- Full business module implementation.
- Agent-assisted payment implementation.
- Complete production schema.
- RabbitMQ implementation.
- Full frontend implementation.
- ElectroCo V2 implementation.
- Self-hosted runner registration.
- Full deployment implementation.
- Unapproved technology upgrades.
- Repository ruleset changes.
- Commit, push, PR publication, or merge without approval.

## 24. Required Final Report

Return a structured report with the following sections.

### A. Repository Status

- Original branch.
- Working-tree status.
- Latest develop commit.
- PR #13 status.
- Current foundation branch.
- Phase 1 tag verification.

### B. Official Requirements Review

- Student Brief availability.
- Source sections inspected.
- Requirements verified.
- Compliance matrix.
- Conflicts and unresolved questions.

### C. Decision Alignment

- Accepted decisions.
- Superseded decisions.
- Provisional decisions.
- Deferred decisions.
- Instructor-dependent decisions.
- Preserved AQ decisions.

### D. JPA Foundation Revision

- Dependencies changed.
- Configuration changed.
- Persistence strategy.
- Financial safety constraints.
- New tests.
- Remaining limitations.

### E. Architecture and Database Changes

- Module boundaries.
- Contract changes.
- Database design changes.
- ADR updates.
- Migration ownership.

### F. Team Responsibilities

- Updated ownership matrix.
- Role-rotation review.
- Any required team approval.
- Potential workload imbalance.

### G. Validation Evidence

For every validation command:

- Exact command.
- Exit code.
- Actual result.
- Test counts.
- Warnings or failures.
- Report locations.

### H. Changed Files

List every modified and newly created file, with its purpose.

### I. Development Readiness

For each team member:

- Ready-to-start tasks after merge.
- Blocked tasks.
- Required dependencies.
- Recommended first feature branch.

### J. Final Verdict

Choose one:

- READY FOR HUMAN REVIEW.
- READY WITH NON-BLOCKING LIMITATIONS.
- BLOCKED — APPROVAL OR CLARIFICATION REQUIRED.

Explain the verdict.

Suggest a commit message, such as:

`build: align Phase 2 foundation with approved JPA architecture`

Do not commit or push.

Wait for explicit authorization before updating PR #13.

Begin with repository inspection, PR status verification, and official source review.
````

</details>

## Phase 2 approved decision update prompts

On 3 December 2026, the requester supplied **PayLink — Update Approved Team Decisions and Align Project Documentation** and followed it with **Resume the Approved Decision Update Task**. The follow-up authorized documentation edits on the existing foundation branch for PR #13 while it remained open. The combined request was to verify the official Student Brief, record self-funded agent payments and Admin-only agent creation, agent cash wallet transfers, payer-scoped idempotency and the performance test method, then align active Phase 2 design and requirements traceability. The requested handoff was a validated local diff and a report for human review before any commit or push.

In **Publish the Approved Phase 2 Decision Updates**, the requester approved the documentation alignment and authorized committing the nine reviewed files, pushing the existing foundation branch and updating PR #13. The request also calls for verification of GitHub Actions on the published commit. Teammate review and merge authorization remain separate.

## AH-003C Shared Java Contracts prompt

<details>
<summary>Original implementation prompt supplied by Ahmed</summary>

````text
# PayLink — AH-003C: Implement Shared Java Contracts

## Authorization

Proceed with implementation of the AH-003B
PayLink Shared Contracts 0.1.0-review proposal.

Ahmed authorizes the contract-first implementation
direction and the proposed initial Java contract set.

Do not wait for teammate business implementations.

Do not claim that Sama, Basmala or the instructor
have approved the exact declarations.

## 1. Repository Preparation

Inspect the current branch, HEAD and working tree.

Fetch origin.

Verify the latest develop baseline.

Previously verified develop:

ce28ac70c38364c59e130330b52b2502737bbe80

Check PR #14 and newly published teammate work.

Preserve all existing changes.

If develop has advanced, inspect the changes and
check compatibility before proceeding.

Create an independent branch:

feature/shared-module-contracts

from the verified origin/develop.

Do not stack this branch on PR #14.

Stop if unexpected local changes or incompatible
teammate contracts exist.

## 2. Implementation Scope

Implement the eleven proposed Java files from
the complete AH-003B section L specification.

Base package:

com.paylink.paylink

Files:

shared/ContractValues.java
shared/ContractIds.java
accounts/api/AccountPort.java
auth/api/ActorContext.java
wallet/api/WalletPort.java
catalog/api/CatalogPort.java
fees/api/FeePort.java
integration/api/BillerAdapter.java
payments/api/PaymentUseCases.java
fraud/api/FraudPort.java
audit/api/AuditPort.java

Reuse the existing shared/Money.java.

Do not duplicate or silently modify Money.

Preserve the proposed module dependency direction.

Use Java records, sealed interfaces and ordinary
interfaces as specified.

Follow existing Java and Checkstyle conventions.

## 3. Pre-Implementation Contract Review

Before writing the files, resolve structural
inconsistencies in the proposed declarations.

Review these specific points:

A. Fraud attempt information

Determine how Fraud can obtain the qualifying
attempt count for velocity evaluation.

Do not finalize instructor-dependent thresholds,
attempt qualification or exposure policies.

B. Account blocking

Identify the future Accounts-owned block command.

Do not implement or silently freeze unresolved
automatic/manual block policy.

C. Audit actor propagation

Ensure the Wallet implementation can obtain the
trusted actor and correlation information needed
for required financial audit facts.

Do not trust client-supplied actor information.

Do not introduce a dependency cycle.

D. Payment result representation

Review whether PaymentView sufficiently represents
the original successful payment result and safe
provider receipt required for HC-01.

Preserve the distinction between internal evidence
and customer-visible result data.

E. Commission calculation and posting

Preserve Basmala's calculation responsibility and
Sama's ledger posting responsibility.

Do not create zero-value ledger postings.

F. Dispatch recovery

Keep dispatch claim, actual send evidence and
definitive outcome distinct.

Do not implement or silently resolve ambiguous
dispatch recovery in this contract-only task.

Make small structural corrections where justified
by existing approved decisions.

Document every deviation from AH-003B.

If a correction requires a new financial,
security or instructor-dependent policy decision,
stop and request human review.

Do not silently invent a policy.

## 4. Contract Validation

Implement the reviewed structural validation:

- Non-null required fields.
- Non-nil UUID identities.
- Nominal identity type separation.
- Bounded case-sensitive identifier tokens.
- Immutable copies of maps and lists.
- Valid subscriber field structures.
- Strict UTF-8 encodability.
- Exact EGP validation.
- NUMERIC(18,2) range validation.
- Rejection of supplied scale above two.
- Positive principal.
- Non-negative fee.
- Exact principal-plus-fee total.
- Definitive provider outcome evidence.
- Consistent hold and movement identity.

Do not round invalid supplied amounts.

Do not change Money.equals semantics.

Do not confuse structural DTO validation with
authentication, authorization or provider
evidence verification.

## 5. Financial Contract Documentation

Add appropriate JavaDoc for important guarantees.

Wallet:

- Full principal-plus-fee hold.
- No posting for insufficient funds.
- Stable operation identity.
- Matching replay returns original movement.
- Changed operation material conflicts.
- Capture and release are mutually exclusive.
- Disposal derives financial data from the hold.
- Posting joins the caller transaction.
- Required audit failure causes rollback.

Accounts:

- Trusted payer identity.
- Admission lock joins caller transaction.
- Wallet ownership resolution.
- Replay is resolved before new admission effects.

Integration:

- No HTTP under financial database locks.
- Timeout does not establish definitive failure.
- Definitive evidence must be authoritative.
- Stable provider correlation.
- No blind redispatch after ambiguous submission.

Payment:

- Payer-scoped idempotency.
- Original reference and result/current state.
- Changed-intent conflict.
- No repeated admission or financial effects.

These are contract guarantees, not claims that
their implementations already exist.

## 6. Contract Tests

Create focused JUnit Jupiter tests.

Suggested organization:

src/test/java/com/paylink/paylink/shared/
    ContractIdsTests.java
    ContractValuesTests.java

src/test/java/com/paylink/paylink/accounts/api/
    AccountPortTests.java

src/test/java/com/paylink/paylink/auth/api/
    ActorContextTests.java

src/test/java/com/paylink/paylink/wallet/api/
    WalletPortTests.java

src/test/java/com/paylink/paylink/catalog/api/
    CatalogPortTests.java

src/test/java/com/paylink/paylink/fees/api/
    FeePortTests.java

src/test/java/com/paylink/paylink/integration/api/
    BillerAdapterTests.java

src/test/java/com/paylink/paylink/payments/api/
    PaymentUseCasesTests.java

src/test/java/com/paylink/paylink/fraud/api/
    FraudPortTests.java

src/test/java/com/paylink/paylink/audit/api/
    AuditPortTests.java

Adjust test organization if a simpler structure
better matches repository conventions.

Cover valid construction and meaningful invalid
boundary cases.

Include:

- Null and nil UUID rejection.
- Identity equality and type separation.
- Token length and character boundaries.
- Case-sensitive identifiers.
- Non-EGP rejection.
- Negative and zero amount rules.
- Excess fractional precision.
- Maximum monetary range and overflow.
- Exact total comparison across valid scales.
- Defensive collection copying.
- Invalid subscriber fields.
- Duplicate subscriber schema names.
- Invalid UTF-8 input.
- Missing definitive outcome evidence.
- Hold ID and movement ID mismatch.
- Invalid limit ranges.
- Required actor and audit fields.

Use parameterized tests where appropriate.

Do not create meaningless tests solely to
increase coverage.

Do not claim that DTO tests prove real financial
posting, authorization or transaction safety.

## 7. Module Dependency Verification

Verify:

- Integration does not depend on Payment.
- Accounts does not depend on Wallet implementation.
- Exported APIs do not expose JPA entities.
- Exported APIs do not import payments.domain.
- No module accesses another module's repositories.
- No circular module dependencies are introduced.

Use existing tooling where possible.

Do not introduce ArchUnit or other new Maven
dependencies without separate authorization.

## 8. Documentation

Update the relevant existing documentation:

docs/phase2/module-contracts.md
docs/phase2/database-foundation.md
docs/phase2/development-roadmap.md

Update the existing decision register only where
needed to record actual proposal status.

Document:

- Exact implemented signatures.
- Stable PL-* contract identifiers.
- Contract version 0.1.0-review.
- Owners and consumers.
- Ahmed authorization.
- Pending teammate confirmation.
- Pending instructor decisions.
- Structural corrections from AH-003B.
- Deferred contracts and implementation work.

Record the proposed migration allocation:

V1 accounts_base
V2 wallet_accounts
V3 audit_facts
V4 base_ledger_and_funding
V5 catalog_electroco_base
V6 fee_rules
V7 payment_admission
V8 payment_ledger_links
V9 fraud_attempts

Mark these versions as proposed and unreserved
unless actual coordination establishes otherwise.

Do not create SQL migrations.

Do not mark instructor-dependent decisions as
resolved.

## 9. Team Handoff

Prepare exact implementation handoffs for:

Sama:
- Accounts
- Authentication
- Wallet and Ledger
- Transaction guarantees
- Audit actor propagation
- Proposed migration dependencies

Basmala:
- Catalog
- Fees
- Biller Integration
- Provider evidence mapping
- Subscriber field conventions
- Proposed migration dependencies

Use the actual implemented Java declarations,
not outdated AH-003A draft signatures.

State that owner review remains pending.

## 10. Verification

Run the targeted contract tests.

Then run:

.\mvnw.cmd clean verify

Inspect:

- Compilation.
- Surefire results.
- Failsafe results.
- Checkstyle.
- JaCoCo reports.
- Existing regression tests.
- Module dependency direction.

Report actual commands, exit codes, counts
and report locations.

Distinguish coverage of structural contracts
from coverage of business domain behavior.

Do not claim that the final domain coverage
requirement is satisfied by DTO tests.

Fix genuine implementation and formatting issues.

Do not disable checks or weaken tests.

## 11. Prompt Log

Follow the repository's existing prompt-log
and AI attribution conventions.

Record the actual prompt, tool/model, changes,
verification results and limitations.

## 12. Restrictions

Do not implement:

- Payment orchestration.
- Payment idempotency.
- Real Accounts or Wallet services.
- Ledger posting.
- Fee calculation strategies.
- ElectroCo HTTP adapters.
- Fraud policy.
- Audit persistence.
- JPA entities or repositories.
- REST controllers.
- Spring beans.
- Flyway migrations.
- RabbitMQ or outbox.

Do not create temporary AH-004A interfaces.

Do not modify AH-002 state-machine files.

Do not add dependencies.

Do not commit, push, open a PR or merge.

Leave changes available for human code review.

## 13. Final Report

Return:

A. Repository Status
B. Implemented File Manifest
C. Structural Corrections to AH-003B
D. Complete Production Source Code
E. Complete Test Source Code
F. Contract and Dependency Review
G. Test Results
H. Checkstyle and Coverage Results
I. Documentation Changes
J. Sama Handoff
K. Basmala Handoff
L. Remaining Decisions and Limitations
M. Git Diff Summary and Final Status

Finish with:

READY FOR SHARED CONTRACT CODE REVIEW

or:

BLOCKED — DECISION REQUIRED

Stop and wait for human review.
````

</details>
