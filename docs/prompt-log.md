# Prompt Log

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-17 | Sama | Finalization PR 1/4 — resume implementation | OpenAI Codex | Resume the existing PR #43 branch; implement member-accepted D15 and E02–E06 recommendations wherever authorized, keep instructor-pending behavior inactive, test comprehensively, update the decision and implementation records, and publish on the existing PR. | Added Admin-only, evidence-backed account verification with durable history and audit; explicit demo-profile Admin/Support provisioning using externally supplied Argon2id credentials; and configurable persisted failed-login lockout. Verification and lockout are disabled by default pending TA confirmation. E03/E04 session behavior remains as already implemented; E05 remains deferred. Corrected the schema sequence to preserve Notifications V11 and add verification V12 and lockout V13. Updated architecture, traceability, contracts, roadmap, decisions and instructor clarifications. Confirmed this repository still has no Spring Security request filter or protected REST controller; general HTTP security remains out of scope. | Detached-worktree `clean verify` passed on commit `131eb10`: Surefire 343/343 and PostgreSQL Failsafe 210/210, zero failures/errors/skips; all 13 migrations validated and the V4→V5→V13 upgrade passed. JaCoCo overall line/branch coverage is 92.36%/76.95%, and the configured domain-line gate passed. Checkstyle reported 0 violations; `git diff --check` was clean. On pushed PR head `fef8a5b`, both CI workflows passed Maven Verify with PostgreSQL/Checkstyle, OpenAPI Validation, Docker Build and Smoke Test, Build and Test, and Python Provider Tests. PR #43 is ready for review; no instructor approval is claimed and D15/E06 remain gated off. |
| 2026-12-16 | Sama | Finalization PR 1/4 — Account Verification & Authentication Policies | OpenAI Codex | Inspect latest `origin/develop`, previous Accounts/Auth merge status, and D15/AQ-02/E02–E06; complete only requirements authorized by current decisions, run full verification, and prepare a focused branch/PR. | Fetched `origin/develop` at `22762fe` and created `feature/account-verification-auth-policies`. Merge history confirms Accounts registration/blocking and Authentication sessions are already integrated (PRs #23, #35, #37, #38); the requested branch contains these existing implementations. Account registration already initializes Basic verification, and Auth already has Argon2id credential checks, opaque digest-only bearer tokens, configurable eight-hour absolute/30-minute idle expiration, persisted current-role lookup, concurrent independent sessions, single-session logout, and audit. D15/AQ-02 remains TA-pending; E02 has no approved privileged bootstrap; E05 is deferred without identity proof/delivery; E06 lockout remains explicitly disabled pending policy confirmation. No feature source or migration was added because those unresolved policies do not authorize their implementation; this entry records the scope decision. | Full `clean verify` could not complete: `clean` stopped while deleting the nested `target/pr28-fix/.git` tree, so no further cleanup was attempted. `verify` then compiled all 127 production and 59 test source files; Surefire: 332 tests, 0 failures, 0 errors, 3 skipped; Failsafe: 48 total, 0 assertion failures, 17 initialization errors from unavailable Docker, 31 skipped. JaCoCo domain line coverage was 60.71% and failed the 70.0001% gate because PostgreSQL-backed tests could not start. Separate `checkstyle:check` passed with 0 violations. Draft PR #43 is open, mergeable and review-required; both hosted runs passed Maven Verify, Build and Test, Docker Build and Smoke Test, OpenAPI Validation, and Python Provider Tests. No clean local full-verification or instructor approval is claimed. |
| 2026-12-13 | Ahmed | AH-010E Production FraudService | OpenAI Codex | Implement the existing FraudPort using FraudPolicy, FraudProperties and Fraud-owned attempt persistence; preserve transaction, ownership and D49 contracts; add focused unit/PostgreSQL tests and update the existing roadmap, contracts, traceability and prompt log. | Added the Spring-managed FraudService, normalized persistence/evaluation time, configured rolling-window count and limits conflict validation, principal/total amount bases, explicit rejection precedence and velocity expiry propagation. Added service unit and PostgreSQL port integration coverage; no migration or dependency was added. | **APPROVED** for the scoped AH-010E implementation. Focused Fraud/contract tests passed 59/59. RED/GREEN verified the limit conflict guard: disabling it produced one expected test failure; restoring it passed. Full `clean verify` passed 272 Surefire and 124 PostgreSQL Failsafe cases with zero failures, errors or skips; Checkstyle reported zero violations. Architecture and 18 contract tests passed. JaCoCo: FraudService 43/43 lines and 11/14 branches; project 92% lines, 82% branches. `git diff --check` passed. Replay/active-block eligibility, Accounts block writes and wallet/orchestration effects remain coordinator obligations. No commit or push. |
| 2026-12-13 | Ahmed | AH-011A bill inquiry and quote persistence | OpenAI Codex | Resume the interrupted implementation in `D:/Projects/PayLink-payment-inquiry-quote`; preserve the worktree; diagnose PostgreSQL test and context wiring; complete inquiry, pricing, and immutable quote persistence; verify transaction boundaries, Catalog contract impact, and approved E19 timeout default; run full verification and prepare a review report without committing. | Removed `@Lazy` after its context failure mode was traced, verified eager PostgreSQL-backed application wiring, enforced `Propagation.NEVER` at inquiry entry, directly injected the quote repository, completed the five-second D31 ElectroCo inquiry timeout default, and added a caller-transaction regression. | **APPROVED** after mentor review. `mvnw clean verify`: 280 Surefire and 127 Failsafe tests; zero failures, errors, skips, or Checkstyle violations. Focused inquiry suite: 35/35; PostgreSQL `PaymentInquiryPersistenceIT`: 9/9. JaCoCo: 92.85% instructions, 92.09% lines, 81.80% branches. Architecture 1/1 and contract tests 18/18 pass; `git diff --check` is clean. Basmala Catalog/Integration coordination and E19 instructor confirmation remain pending. |
| 2026-12-17 | Sama | Finalization PR 2/4 - Card Provider Mock & Integration | OpenAI Codex | Implement the Card Provider integration from the supplied finalization brief on a separate feature branch based on latest `develop`; preserve PR #43 and its work, use a mock provider and safe recovery semantics, add persistence and tests, update the required project documentation, run the requested checks, then commit, push, and open a PR into `develop`. | Added the Card Provider HTTP port/adapter, deterministic Python mock, durable V14 top-up intent and recovery data, application orchestration with reserve/provider/status/confirmed-credit boundaries, Compose/CI wiring, tests and traceability. Kept PR #43's V12/V13 changes out; V14 is documented to merge after #43. | Local verification: `clean verify` passed 341 Surefire and 203 PostgreSQL Failsafe tests with zero failures/errors/skips; JaCoCo domain line gate passed; Checkstyle had zero violations. Provider runner: card 7/7 and ElectroCo regression 6/6; Docker smoke script: 4/4; Compose configuration and image builds passed. Runtime smoke confirmed API/PostgreSQL and both mocks healthy and generated OpenAPI reachable; OpenAPI validation passed with two existing lint warnings. The runtime smoke does not exercise a payment flow. Instructor confirmation for top-up limits/graded eligibility remains pending; hosted CI/PR publication is pending at log time. |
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
| 2026-12-05 | Ahmed | AH-002 Payment Domain State Machine | OpenAI Codex (`gpt-6.2-sol`) | [Original implementation prompt](#ah-002-payment-domain-state-machine-prompt) | Implemented an internal eight-state graph with nine legal transitions, fail-fast null handling, and exhaustive JUnit tests for all 64 ordered state pairs. Final `mvnw.cmd clean verify` on Java 27 passed 87 Surefire and 6 Failsafe invocations, including all 82 new invocations and all 11 foundation tests, with zero failures, errors, skips, or Checkstyle violations. JaCoCo reported 100% line coverage across the three new classes and 100% branch coverage for `PaymentStateMachine`. | Ahmed confirmed that he reviewed and understood the implementation and accepted it for PR preparation after ChatGPT's source-level review. Codex verified the lifecycle against Student Brief §2.5 and ran the local tests. Teammate GitHub review was pending during PR preparation. The component validates state edges. Orchestration, wallet effects, recovery, and idempotency remain separate. Payment Idempotency remains the designated D44 TDD feature. |
| 2026-12-12 | Ahmed | AH-API-01 First Payment REST API Contract Design | OpenAI Codex | [Task scope supplied for AH-API-01](api/README.md) | Prepared documentation-only OpenAPI 3.1 contracts for inquiry, execute and get-payment operations. Mapped actual `PaymentUseCases`, `ActorContext`, `Money`, Catalog, Fee and provider contracts; marked all endpoints planned; preserved E19 and authentication/session uncertainties; documented teammate dependencies and illustrative first-payment/replay/conflict/expiry/rejection/Unknown flows. | Ready for Ahmed review only. No controller, service, Java source, migration, infrastructure, commit, push or PR was created. YAML syntax, local component references, operation IDs, examples and Git whitespace were validated with the evidence recorded in the external review report. Full OpenAPI semantic validation depends on available compatible tooling. |
| 2026-12-13 | Ahmed | AH-API-01 Contract Review Corrections | OpenAI Codex | Correct F-API-01 through F-API-07 in the existing documentation-only worktree; preserve three planned endpoints and Java scope; produce a corrected external review report. | Documented the missing created-versus-replayed disposition, removed unsupported inquiry attempt/deadline guarantees, enforced receipt-only-for-COMPLETED with JSON Schema, applied role/ownership disclosure policy, added the opaque-Bearer challenge, completed current Payment failure/outcome mapping, and recorded server-side validation limits and AH-008 integration work. | Redocly CLI 2.91.0 validated the OpenAPI 3.1 description with exit 0 and only the intentional missing-license/localhost warnings. AJV 8.17.1 JSON Schema 2020-12 checks passed 96 assertions, including examples, receipt conditionals, identifiers, tokens, money, all states, client-field rejection and auth definitions. The same commands passed after relocation to a separate worktree; the API README records repository-relative commands. Documentation only; human approval remains required. |
| 2026-12-13 | Ahmed | AH-API-01 Approved Payment and REST Decisions | OpenAI Codex | Record Ahmed's eight explicit Payment/REST approvals using existing decision identifiers, reconcile D21 with brief traceability, align existing contracts and OpenAPI, validate and report without publishing. | Updated D16, D21, D27, D31 and D40, the dated approval register, instructor register, module contracts, roadmap, traceability, API README/OpenAPI and this log. AH-008 must expose durable create-versus-replay disposition. | Redocly CLI 2.91.0 validated OpenAPI 3.1 with two informational warnings. AJV 8.17.1 JSON Schema 2020-12 passed 150 assertions including 31 request/response examples. The official Student Brief PDF could not be located for reinspection. The existing traceability record and requirements pack document replay requirements and no prescribed hash format. E19 remains pending instructor confirmation. Cross-owner details remain with Sama and Basmala. No Java, migration or application dependency changed. No commit or push. |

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

## AH-002 Payment Domain State Machine prompt

<details>
<summary>Original implementation prompt supplied by Ahmed</summary>

````text
# PayLink — AH-002: Payment Domain State Machine

## Role

Act as a senior Java backend engineer and software
architect implementing Ahmed's first business-domain
task in PayLink.

## Verified Baseline

Repository: ahmed4khaled/PayLink

Expected branch:
feature/payment-state-machine

Verified base commit:
ce28ac70c38364c59e130330b52b2502737bbe80

Environment:
Windows, PowerShell, Java 27, Maven Wrapper,
Docker Desktop and PostgreSQL Testcontainers.

The baseline passed all 11 tests with zero
Checkstyle violations.

## Objective

Implement the internal Payment State Machine
as a small, independently testable domain component.

Do not implement payment orchestration,
financial effects, persistence, or public APIs.

## 1. Pre-Implementation Verification

Verify:

- Current branch.
- Exact HEAD.
- Working tree cleanliness.
- Existing package and test conventions.

Stop if unexpected changes or branch mismatches exist.

Inspect the authoritative Student Brief, if accessible,
and the following repository sources:

- docs/requirements.md
- docs/design/payment-state.puml
- docs/phase2/team-decisions.md
- docs/phase2/module-contracts.md
- docs/phase2/database-foundation.md
- docs/phase2/development-roadmap.md

Focus on Section 2.5, FR-11, FR-12, FR-13,
US-013, US-014, D11, D28 and D29.

If the transition rules conflict with authoritative
sources, stop and report the conflict.

Do not silently resolve it.

## 2. Package and File Scope

Create the following production files:

src/main/java/com/paylink/paylink/payments/domain/
    PaymentStatus.java
    PaymentStateMachine.java
    InvalidPaymentTransitionException.java

Create the following test file:

src/test/java/com/paylink/paylink/payments/domain/
    PaymentStateMachineTests.java

Keep this implementation internal to the Payment
module. Do not introduce exported module contracts.

## 3. PaymentStatus

Define exactly eight enum constants:

INITIATED
FUNDS_HELD
SENT_TO_BILLER
COMPLETED
FAILED
UNKNOWN
REJECTED
REFUNDED

INITIATED is the only initial state.

These names are internal Java identifiers.
Do not freeze database or JSON representations.

## 4. Legal Transition Graph

Allow exactly these nine transitions:

INITIATED -> FUNDS_HELD
INITIATED -> REJECTED
FUNDS_HELD -> SENT_TO_BILLER
SENT_TO_BILLER -> COMPLETED
SENT_TO_BILLER -> FAILED
SENT_TO_BILLER -> UNKNOWN
UNKNOWN -> COMPLETED
UNKNOWN -> FAILED
FAILED -> REFUNDED

Reject every other transition.

Reject self-transitions.

COMPLETED, REJECTED and REFUNDED are terminal
within the current approved scope.

FAILED is not terminal because the mandatory
hold release must still be recorded.

UNKNOWN must not transition directly to REFUNDED.

Retry exhaustion does not produce a transition.

Completed-payment refunds are deferred.

## 5. State Machine Design

Use plain Java.

Prefer an EnumMap and EnumSet transition table.

Ensure the transition table cannot be modified
through exposed mutable collections.

Keep the class stateless and safe for concurrent
use without shared mutable payment state.

Proposed internal method signatures:

PaymentStatus initialStatus();

boolean canTransition(
    PaymentStatus current,
    PaymentStatus target
);

PaymentStatus transition(
    PaymentStatus current,
    PaymentStatus target
);

boolean isTerminal(PaymentStatus status);

Follow existing Java and Checkstyle conventions.

Use a clear, consistent fail-fast null policy.

The transition method must return the target state
only when the transition is legal.

Otherwise, throw InvalidPaymentTransitionException.

Include the source and target states in the
exception message.

Do not introduce Spring annotations, dependency
injection, JPA annotations, network calls,
timestamps, or external libraries.

Document that this class validates state edges
only. It does not verify financial or provider
evidence.

Future application orchestration must establish
the required facts before requesting transitions.

In particular:

- FUNDS_HELD requires a successful hold.
- SENT_TO_BILLER must follow the approved dispatch
  protocol, including the committed dispatch claim.
- COMPLETED requires definitive success and the
  required atomic financial settlement.
- FAILED requires definitive failure.
- REFUNDED requires successful hold release.

Do not simulate or implement those effects here.

## 6. Unit Tests

Use the existing JUnit conventions.

Implement tests for:

A. Initial State
- INITIATED is returned as the initial state.
- Exactly eight enum states exist.

B. Exhaustive Transition Matrix
- All 64 ordered pairs of states.
- Exactly nine legal transitions.
- Exactly 55 illegal transitions.
- All self-transitions are rejected.
- canTransition and transition agree.

Use parameterized tests where appropriate.

Define expected transitions independently in the
test code. Do not derive expected outcomes from
the production transition table.

C. Successful Lifecycle
INITIATED -> FUNDS_HELD -> SENT_TO_BILLER
-> COMPLETED

D. Confirmed Failure and Release
INITIATED -> FUNDS_HELD -> SENT_TO_BILLER
-> FAILED -> REFUNDED

E. Unknown Resolved Successfully
INITIATED -> FUNDS_HELD -> SENT_TO_BILLER
-> UNKNOWN -> COMPLETED

F. Unknown Resolved as Failure
INITIATED -> FUNDS_HELD -> SENT_TO_BILLER
-> UNKNOWN -> FAILED -> REFUNDED

G. Rejected Admission
INITIATED -> REJECTED

H. Terminal State Rules
- COMPLETED is terminal.
- REJECTED is terminal.
- REFUNDED is terminal.
- FAILED is not terminal.
- UNKNOWN is not terminal.
- Other non-terminal states are not terminal.

I. Illegal Transitions
- INITIATED -> COMPLETED
- FUNDS_HELD -> COMPLETED
- UNKNOWN -> REFUNDED
- COMPLETED -> REFUNDED
- Every outgoing transition from terminal states.

J. Null Handling
- Null current state.
- Null target state.
- Null terminal-state argument.
- Verify the selected fail-fast behavior.

Do not start a Spring context for these unit tests.

Do not claim that lifecycle tests prove wallet
settlement, idempotency, or crash recovery.

## 7. Validation

First run the targeted tests:

.\mvnw.cmd "-Dtest=PaymentStateMachineTests" test

Then run the complete verification:

.\mvnw.cmd clean verify

Report:

- Exact commands and exit codes.
- New unit test invocation count.
- Total unit and integration test counts.
- Failures, errors and skipped tests.
- Checkstyle results.
- JaCoCo coverage for the new domain classes.
- Existing foundation test regression results.

Inspect the actual generated reports.

Do not disable tests or quality checks.

If an unrelated foundation failure occurs,
report it instead of modifying unrelated code.

## 8. Restrictions

Do not:

- Create database migrations.
- Create Payment entities or repositories.
- Implement Wallet or Account interfaces.
- Implement idempotency.
- Implement Fraud or Audit.
- Implement REST endpoints.
- Implement RabbitMQ or Outbox.
- Add Maven dependencies.
- Modify CI workflows.
- Modify unrelated files.
- Freeze exported DTOs or module contracts.
- Change branches.
- Commit, push, merge, or open a PR.

Ahmed's designated formal TDD feature remains
Payment Idempotency under D44.

Do not misrepresent this lifecycle task as the
required formal Red-Green-Refactor submission.

## 9. Final Output

Return:

A. Requirement and Decision Traceability
B. Design Explanation
C. Files Created or Modified
D. Complete Source Code of the New Files
E. Test Matrix and Test Results
F. Maven Verification and Quality Results
G. Final Git Status and Diff Summary
H. Limitations and Remaining Work
I. Suggested Prompt Log Entry
J. Recommended Commit Message

Suggested commit subject:

feat(payments): implement payment state machine

Include the actual AI tool and model attribution
required by the repository's AI usage policy
in the proposed commit message and prompt log.
Do not invent the model identity.

Do not commit.

Finish with:

READY FOR HUMAN CODE REVIEW

or:

BLOCKED

Stop after implementation and reporting.
````

</details>

## AH-004A Payment Idempotency TDD — RED

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-06 | Ahmed | AH-004A, HC-01 and FR-10 | OpenAI Codex (`gpt-6.2-sol`) | Build the smallest executable customer-payment baseline with the merged ports and state machine. Pass one payment, then run the same payer/quote/key twice and capture the expected failure. Stop at RED. | Added an unwired Payment implementation and recording test doubles. The passing case completed one EGP 352.50 payment. The replay case completed two independent payments and duplicated each effect. | RED reproduced. Both calls reached real Payment orchestration, and the assertions failed on identity, result, effect counts and the fake wallet balance. Human review and the Git commit sequence are pending. |

The local `feature/payment-idempotency` branch started at `3a6e91b066efdc502f10f0b45b66ddba48eebeb5`, the `develop` SHA verified during AH-003D and still matched by the cached `origin/develop` ref. GitHub fetch, fast-forward pull and API verification timed out on this run. Docker Desktop's Linux daemon answered successfully. The existing suite passed before the code changes (`.\mvnw.cmd -o clean verify`, exit 0, 135 Surefire and 6 PostgreSQL integration tests, zero Checkstyle violations).

Source at the time of execution, identified by SHA-256 of the working-tree bytes on Windows:

- `src/main/java/com/paylink/paylink/payments/domain/PaymentApplication.java` — `3afe892a4f7d2e6d35d6ecb89d27534cde9e41ce32ff6d8276fcdad4bc2e8a26`
- `src/test/java/com/paylink/paylink/payments/domain/PaymentIdempotencyTests.java` — `3788c5a57512f443338a1187db4a367ca91db7afeaedb7d9a41ad6b4c5d344fb`

On 2026-12-06 at 19:18:12 Cairo time, `.\mvnw.cmd -o '-Dtest=PaymentIdempotencyTests#completesOnePayment' test` finished with exit 0. One test ran with zero failures, errors or skips.

At 19:18:33 Cairo time, `.\mvnw.cmd -o '-Dtest=PaymentIdempotencyTests#identicalReplayReturnsOriginalResultAndChargesOnce' test` finished with exit 1. The `assertAll` at line 92 reported this failure (Surefire excerpt):

```text
[ERROR] Tests run: 1, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 1.852 s <<< FAILURE! -- in com.paylink.paylink.payments.domain.PaymentIdempotencyTests
HC-01: identical payment replay (4 failures)
org.opentest4j.AssertionFailedError: same payment reference ==> expected: <PaymentReference[value=4611b726-8474-437b-b93e-f6cd02b78811]> but was: <PaymentReference[value=2b207441-9b70-4027-8e32-431053ed8c8c]>
org.opentest4j.AssertionFailedError: same recorded successful result ==> expected: <PaymentView[reference=PaymentReference[value=4611b726-8474-437b-b93e-f6cd02b78811], state=COMPLETED, principal=Money[amount=350.00, currency=EGP], fee=Money[amount=2.50, currency=EGP], total=Money[amount=352.50, currency=EGP], resultCode=Optional[PAID], receiptReference=Optional[receipt:4611b726-8474-437b-b93e-f6cd02b78811]]> but was: <PaymentView[reference=PaymentReference[value=2b207441-9b70-4027-8e32-431053ed8c8c], state=COMPLETED, principal=Money[amount=350.00, currency=EGP], fee=Money[amount=2.50, currency=EGP], total=Money[amount=352.50, currency=EGP], resultCode=Optional[PAID], receiptReference=Optional[receipt:2b207441-9b70-4027-8e32-431053ed8c8c]]>
org.opentest4j.AssertionFailedError: one logical payment and one set of effects ==> expected: <Effects[payments=1, attempts=1, evaluations=1, holds=1, submissions=1, captures=1, holdAudits=1, captureAudits=1, allAudits=2]> but was: <Effects[payments=2, attempts=2, evaluations=2, holds=2, submissions=2, captures=2, holdAudits=2, captureAudits=2, allAudits=4]>
org.opentest4j.AssertionFailedError: reserve the total once ==> expected: <Money[amount=647.50, currency=EGP]> but was: <Money[amount=295.00, currency=EGP]>
```

The available balance and posting counts come from recording test doubles. This run covers the synchronous confirmed customer path. `inquire`, `get`, `applyOutcome` and other provider outcomes report unsupported operations. Database-backed replay, concurrency, transaction rollback, provider recovery and the canonical fingerprint remain future work. This records the local run. The brief's graded RED → GREEN → refactor history requires later commits.

On the RED branch, `.\mvnw.cmd -o '-Dtest=!PaymentIdempotencyTests' verify` finished at 19:19:42 Cairo time with exit 0 and zero Checkstyle violations. Surefire ran the 135 existing unit/web tests and also selected the six PostgreSQL integration tests. Failsafe reran those six integration tests. The focused RED report remained in `target/surefire-reports`.

### RED re-run before AH-004B

On 2026-12-06, `git fetch origin` succeeded. Fetched `origin/develop` matched local `develop` and the RED parent, `3a6e91b066efdc502f10f0b45b66ddba48eebeb5`. The Java source hashes matched the earlier RED run. Docker Engine 29.9.3 responded.

- `.\mvnw.cmd -o '-Dtest=PaymentIdempotencyTests#completesOnePayment' test` finished at 19:35:59 Cairo time, exit 0. One test passed.
- `.\mvnw.cmd -o '-Dtest=PaymentIdempotencyTests#identicalReplayReturnsOriginalResultAndChargesOnce' test` finished at 19:36:28 Cairo time, exit 1. One test failed with zero errors or skips. The original `assertAll` at line 92 again reported four assertion failures.

```text
HC-01: identical payment replay (4 failures)
org.opentest4j.AssertionFailedError: same payment reference ==> expected: <PaymentReference[value=68f7dd16-8dfd-419e-b33c-0c680e6b4fa7]> but was: <PaymentReference[value=3373bf87-1039-4b58-a592-c754eaf49148]>
org.opentest4j.AssertionFailedError: same recorded successful result ==> expected: <PaymentView[reference=PaymentReference[value=68f7dd16-8dfd-419e-b33c-0c680e6b4fa7], state=COMPLETED, principal=Money[amount=350.00, currency=EGP], fee=Money[amount=2.50, currency=EGP], total=Money[amount=352.50, currency=EGP], resultCode=Optional[PAID], receiptReference=Optional[receipt:68f7dd16-8dfd-419e-b33c-0c680e6b4fa7]]> but was: <PaymentView[reference=PaymentReference[value=3373bf87-1039-4b58-a592-c754eaf49148], state=COMPLETED, principal=Money[amount=350.00, currency=EGP], fee=Money[amount=2.50, currency=EGP], total=Money[amount=352.50, currency=EGP], resultCode=Optional[PAID], receiptReference=Optional[receipt:3373bf87-1039-4b58-a592-c754eaf49148]]>
org.opentest4j.AssertionFailedError: one logical payment and one set of effects ==> expected: <Effects[payments=1, attempts=1, evaluations=1, holds=1, submissions=1, captures=1, holdAudits=1, captureAudits=1, allAudits=2]> but was: <Effects[payments=2, attempts=2, evaluations=2, holds=2, submissions=2, captures=2, holdAudits=2, captureAudits=2, allAudits=4]>
org.opentest4j.AssertionFailedError: reserve the total once ==> expected: <Money[amount=647.50, currency=EGP]> but was: <Money[amount=295.00, currency=EGP]>
```

## AH-004B Payment Idempotency TDD — GREEN

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-06 | Ahmed | AH-004B, HC-01 and FR-10 | OpenAI Codex (`gpt-6.2-sol`) | Re-run and commit the reviewed RED evidence locally. Implement payer-scoped replay and conflict handling using the accepted quote ID. Verify the focused cases and full suite, then leave GREEN uncommitted for review. | Added a payer/key lookup at the Payment persistence boundary and kept replay and conflict decisions in the application. State saves retain the original payment identity and accepted quote. | Application-level slice. PostgreSQL payment persistence, race handling, and the canonical request fingerprint remain open. |

The local RED commit is `a1446972617bb1a4bcf87b351fb9b38943387f1d`. It contains only the two reviewed Java files and the RED evidence above.

Before changing production code, `.\mvnw.cmd -o '-Dtest=PaymentIdempotencyTests' test` finished at 19:38:06 Cairo time with exit 1. Of seven tests, the single-payment and separate-payer cases passed. Five failed with zero errors or skips.

| Case | Observed on RED |
| --- | --- |
| Identical replay | A new result and duplicate effects. The available balance in the wallet double fell to EGP 295.00. |
| Same payer/key, different quote | The call completed instead of raising a conflict and all effects repeated. |
| Replay after expiry | The call raised `QUOTE_EXPIRED` and performed a second quote read. |
| Replay of rejection | A second rejected payment was recorded, with another fraud attempt and evaluation. |
| Changed correlation ID | The replay returned a new payment and repeated all effects. |

With the GREEN implementation, `.\mvnw.cmd '-Dtest=PaymentIdempotencyTests' test` finished at 19:39:29 Cairo time with exit 0. All seven tests passed. The original HC-01 assertions still require the same reference and result, one set of effects, and EGP 647.50 remaining in the wallet double.

`.\mvnw.cmd clean verify` finished at 19:42:39 Cairo time with exit 0 in online mode. Surefire passed 142 tests, including all seven focused tests. Failsafe passed six PostgreSQL integration tests. Both phases reported zero failures, errors or skips. Checkstyle reported zero violations. The RED evidence is committed locally and the GREEN changes remain unstaged.

Temporary integration choices still present in the slice:

- Payment appends the movement audit facts used in these tests. Move this responsibility to Wallet during financial integration and preserve the audit coverage.
- Operation keys still use `payment:<uuid>:hold` and `payment:<uuid>:capture`. Review alignment with the proposed UUID plus uppercase operation suffix during integration.
- Constructor-supplied limits and daily exposure are local inputs. Production admission still needs the authoritative sources.
- The synchronous path still lacks production transaction boundaries. Deferred and non-confirmed provider outcomes remain unsupported. The tests verify sequential application behavior with recording doubles.
- The accepted quote ID is the intent discriminator for this cycle. The canonical fingerprint and the policy for reusing a quote with a different key remain open.

### GREEN re-run before AH-004C

On 2026-12-06, the reviewed GREEN source and seven tests were re-run before the local GREEN commit.

- `.\mvnw.cmd '-Dtest=PaymentIdempotencyTests' test` finished at 20:25:57 Cairo time, exit 0, with seven passing tests.
- `.\mvnw.cmd clean verify` finished at 20:26:48 Cairo time, exit 0, with 142 Surefire tests, six PostgreSQL integration tests and zero Checkstyle violations. There were zero failures, errors or skips, including all 82 payment state-machine tests.

## AH-004C Payment Idempotency TDD — REFACTOR

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-06 | Ahmed | AH-004C, HC-01 and FR-10 | OpenAI Codex (`gpt-6.2-sol`) | Re-verify and commit GREEN locally, then make a minimal behavior-preserving refactor if justified. Verify the same cases and leave the change for human review. | Extracted the payer-scoped replay lookup and quote-ID comparison into the private `resolveReplay` method. The call remains after authorization and before quote validation or new admission. | A single method makes the early return and conflict path easier to see in `pay`. The immutable identity, persistence interface and test assertions already serve their purpose. |

- RED commit `a1446972617bb1a4bcf87b351fb9b38943387f1d` preserves the original baseline and replay runs above. The single payment passed. The original replay test exited 1 with four failed assertions, including EGP 295.00 remaining instead of EGP 647.50 in the wallet double.
- GREEN commit `54094c8035b7d1674f0e5e77ddf3a5b704a8a0db` preserves the reviewed implementation, seven scenarios and the GREEN re-run. Both Maven commands exited 0 before the commit.
- REFACTOR remains local and uncommitted for human review. Only the private replay logic moved. The state machine, internal persistence interface, public contracts, and all seven tests and their assertions were kept as reviewed.

Post-refactoring verification on 2026-12-06:

- `.\mvnw.cmd '-Dtest=PaymentIdempotencyTests' test` finished at 20:27:49 Cairo time, exit 0, with seven passing tests.
- `.\mvnw.cmd clean verify` finished at 20:28:39 Cairo time, exit 0, with 142 Surefire tests (including all 82 payment state-machine tests), six PostgreSQL integration tests and zero Checkstyle violations.
- Both commands reported zero failures, errors or skips. `git diff --check` passed, and the index was empty. Build reports stayed under the ignored `target` directory.

Remaining integration work:

- The tests prove sequential application behavior. The recording repository is a map-based test double with no concurrency protection. PostgreSQL payment persistence, payer/key uniqueness and protection against concurrent admission remain future work.
- The immutable accepted quote ID is the temporary intent discriminator. Canonical fingerprint fields, encoding and durable comparison remain open, as does reuse of a quote under a different key.
- Payment currently appends financial movement audit facts. Assign those facts to Wallet during financial integration and implement Payment-owned transition audit facts separately.
- Align the operation key format before financial integration. Replace the constructor-supplied daily exposure and limit snapshots with authoritative admission inputs.
- Real transaction boundaries remain future work. Provider HTTP submission must run outside financial database locks. Non-confirmed and deferred outcomes remain unsupported.
- The local application is unwired in Spring and exercises only the customer path. The full agent payment workflow remains future work.

## AH-006A/B Audit Module Implementation and Integration Tests

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-07 | Ahmed | AH-006A/B, FR-25 | OpenAI Codex | Implement the real Audit append port on the verified database foundation. Prove insert-only replay, caller rollback, and concurrent submissions on PostgreSQL. Leave the source for review. | Added a Spring-managed Audit service with a JDBC insert and persisted comparison, plus ten PostgreSQL integration tests. | Ready for source review. The owning modules still need to emit their required events. |

- Local branch `feature/audit-module` starts at fetched `origin/develop` commit `85bbdfa430cb3f7f1e843cc5cc9fe36e8dd6b9d4`. PR #17 and PR #16 are merged into this baseline.
- The stable fact UUID is the V3 primary key and returned Audit ID. The service uses `INSERT ... ON CONFLICT (fact_id) DO NOTHING`, then reads and compares the stored fields for a duplicate key. A material conflict raises an unchecked exception. The append uses `MANDATORY` propagation through the Spring proxy and rolls back with the caller.
- Occurrence instants are truncated to microseconds before binding in UTC. V3 records actor type, account identity or system component, and correlation. The authenticated role remains authorization context. See the [Audit implementation notes](phase2/module-contracts.md#audit-append-implementation--ah-006ab) for replay, caller responsibilities and integration work.
- `.\mvnw.cmd '-Dit.test=AuditServiceIT' verify` finished at 23:32:37 Cairo time with exit 0. Surefire passed 142 tests and Failsafe passed ten Audit integration tests against PostgreSQL 17.12.
- `.\mvnw.cmd clean verify` finished at 23:34:11 Cairo time with exit 0. Surefire passed 142 tests, including all seven AH-004 idempotency tests. Failsafe passed 39 PostgreSQL integration tests, including ten for Audit. Both Maven runs had zero failures, errors, skips or Checkstyle violations.
- The clean JaCoCo report shows 30 of 30 lines and six of six branches covered for the Audit application package. Existing event producers remain to be integrated by their owners.

## AH-009 Independent Fraud domain rules

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-08 | Ahmed | AH-009, FR-18/19/21 | OpenAI Codex | Verify the Student Brief and team decision status, implement independent fraud rules through genuine TDD, and leave a full source review bundle. | Added a pure Fraud policy for blocked accounts, exact single and projected daily limits, and velocity from a supplied count. Callers must supply monetary bases and inputs. | Ready for source review. Persistent enforcement awaits Accounts admission locking and reviewed exposure and attempt policies. |

- Fetched `origin/develop` at `62764479a74883bc5149c0d15e49c56780fce89c` with merged Audit PR #18. The unmodified baseline ran 181 tests with exit 0. Open Payment persistence PR #19 was outside the feature branch.
- Student Brief §2.2 step 4 (p. 2), §2.6 (p. 5) and FR-18/19/21 (p. 9) support the implemented checks. See the [Fraud traceability section](phase2/student-brief-traceability.md#ah-009-and-ah-010-fraud-evidence) for confirmed values and unresolved D22–D27, E09/E10, and AQ-14 details. The policy keeps simultaneous reasons and any velocity block request without imposing precedence.
- RED ran `.\mvnw.cmd '-Dtest=FraudPolicyTests' test` at 18:04:04 Cairo time. Exit 1. Of 25 cases, 13 failed and 12 passed, with zero errors or skips. The initial stub returned `Approved` below the minimum and at the sixth qualifying attempt. The sixth-attempt case expected expiry at `2026-12-08T22:10:00Z` for an attempt at `22:00:00Z`.
- GREEN ran the same command at 18:04:43 Cairo time. Exit 0 with all 25 cases passing. After refactoring, the collection holds only `Rejected` values during evaluation and a helper supplies the no-expiry rejection. The unchanged 25 tests passed again at 18:05:45 Cairo time with exit 0.
- Final `.\mvnw.cmd clean verify` finished at 18:06:55 Cairo time with exit 0. All 167 Surefire tests and 39 PostgreSQL integration tests passed with zero failures, errors, skips or Checkstyle violations. JaCoCo covered 31 of 31 lines and 18 of 18 branches in the Fraud domain, and 466 of 505 lines and 125 of 134 branches project-wide. The evidence was captured from the actual runs without local TDD commits.

## Fraud policy decision resolution · 8 December 2026

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-08 | Ahmed | AH-009 decision update before AH-010 | OpenAI Codex | Record eight approved internal Fraud decisions, review consistency and preserve the reviewed source. | Updated D22–D23, D25–D26 and E09–E10, added D48 for fixed velocity blocks and D49 for outward reason precedence, and aligned the Phase 2 contracts, roadmap and traceability. | Ahmed approved implementation on 8 December. TA grading interpretation remains open and approval by Sama or Basmala is unrecorded. |

- The earlier AH-009 entry records the policy status at its original run. The approved bases, exposure rules, attempt window and precedence now govern future coordination. The reviewed standalone domain and its 25 tests retain the same source.
- At the decision update, the policy could return a velocity request for a blocked snapshot with a count above five. F-22-01 corrects that behavior. The sequential Payment slice still records an attempt before checking an existing block and ignores the requested expiry. See the [Fraud coordination contract](phase2/module-contracts.md#fraud-coordination--ah-009-and-ah-010).

## PR #22 review finding F-22-01

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-08 | Ahmed | F-22-01 | OpenAI Codex (`gpt-6.2-sol`) | Reproduce a velocity expiry on an already-blocked snapshot with a regression test, preserve RED and GREEN in separate local commits, then fix the guard and verify. | Added two blocked-account cases at a supplied count of six, including a case with monetary violations, then gated the velocity rule on a clear account. | Ready for source review. The policy suppresses a new velocity expiry for blocked snapshots and preserves applicable monetary reasons. |

- RED at 21:51:32 Cairo time used `.\mvnw.cmd '-Dtest=FraudPolicyTests' test` with production code unchanged. Exit 1. Of 27 tests, 25 passed and the two new cases failed with an unexpected `VELOCITY_LIMIT_EXCEEDED` and `requestedBlockUntil=Optional[2026-12-08T22:10:00Z]`. Zero errors or skips. The test-only RED commit is `3cb99160c4781369dd23abb3725d304808fea3de`.
- GREEN at 21:52:27 Cairo time ran the same command after the guard change. Exit 0 with all 27 tests passing and zero failures, errors, or skips. The guard needed no refactor.
- Full `.\mvnw.cmd clean verify` finished at 21:53:44 Cairo time with exit 0. All 208 tests passed (169 Surefire and 39 Failsafe on PostgreSQL 17.12), with zero failures, errors, skips, or Checkstyle violations. JaCoCo covered 31/31 lines and 20/20 branches in the Fraud domain and 466/505 lines and 127/136 branches project-wide.
- The future Payment coordinator must skip attempt recording during active blocks. Accounts must enforce the fixed expiry and prevent renewal. Persistent fraud enforcement remains future work.


## PayLink PR #23 team review and corrective implementation

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-09 | Sama Sayed | PR #23 team review corrections | Codex (model not exposed in this session) | [Corrective prompt, verbatim](#pr-23-corrective-prompt) | Inspected repository state; corrected F-23-03 through F-23-06, updated F-23-01 ownership documentation, and partially moved F-23-02 provisioning/lookup APIs to UUID-based Wallet APIs. F-23-02 remains blocked by the existing WalletPort public contract. Maven and Git verification were attempted; results follow below. | Awaiting Ahmed's re-review. No PR approval is claimed. |
| 2026-12-09 | Sama Sayed | PR #23 F-23-02 contract completion and authorized publication | Codex (model not exposed in this session) | [Completion prompt, verbatim](phase2/prompts/f23-02-wallet-contract-completion.txt) | Removed the remaining Accounts-owned identifier import from the Wallet public contract by using validated UUID scalars, updated Payment's boundary conversion and regression tests, and retained the F-23-01 ADR. F-23-03 through F-23-06 were re-inspected and confirmed. Full Windows verification passed; commit and push were authorized and performed after the final audit. | F-23-01 remains accepted. F-23-02 through F-23-06 are corrected. Original implementation prompt/response remain unavailable as documented below; no historical content was reconstructed. PR #23 remains open for Ahmed's human re-review. |

### Original PR #23 implementation prompt and response availability

The earlier Codex conversation that produced PR #23 is not present in the conversation context available for this correction, and the existing Prompt Log contained no PR #23 implementation entry. The exact original prompt(s), AI response, and reported original test results could not be retrieved. They have not been reconstructed. Git history identifies commits `2e035f6` and `d3b4411`, but commit messages do not establish the prompt or response. Accordingly, this log does not attribute the observed mistakes to AI without supporting conversation evidence. The available review findings show why coverage was incomplete: there was no module-cycle regression, no test for initial lookup failure, no whitespace-only password test, no explicit assertion for all five schema kinds, and rollback coverage failed before wallet provisioning. The exact original test run and AI explanation are unavailable.

### Team review and human decision dispositions

The supplied review request records that Ahmed led the team code review with AI assistance. The review transcript itself was not present in this session.

- **F-23-01 — accepted design decision:** retain credential persistence and password hashing in Accounts for current scope to avoid unnecessary complexity. Recorded in ADR-001. This is not a code defect fix; no TA or instructor approval is claimed.
- **F-23-02 — partially corrected, blocked:** provisioning and lookup contracts moved from `wallet.application` to `wallet.api` and use `UUID`; Accounts retains typed `AccountId` internally and `AccountPort.personalWalletId` remains unchanged. The Accounts/Wallet cycle still exists because `WalletPort` imports `AccountPort.AccountId` in public command records. Removing that dependency requires changing an existing shared public contract, for which the supplied request requires approved team change; no such approval was available.
- **F-23-03 — defect corrected:** Java's ledger enum omitted three V2 kinds. Added `CARD_CLEARING`, `BILLER_PAYABLE`, and `FEE_INCOME`; migrations were not changed.
- **F-23-04 — defect corrected:** initial phone lookup was outside persistence translation. Wrapped only that lookup, preserving duplicate behavior and translating runtime lookup failures to `PERSISTENCE_FAILURE` without exposing causes.
- **F-23-05 — defect corrected:** `isEmpty()` admitted whitespace-only passwords. Replaced it with `isBlank()` without trimming valid passwords.
- **F-23-06 — defect corrected:** prior rollback coverage failed during credential insertion. Added a PostgreSQL trigger failure during ledger insertion after account, credential, and wallet writes, then asserted all four record types rolled back. Existing early failure coverage remains.

Observed code and the supplied review support these root causes and corrections. The unavailable earlier conversation prevents verifying who introduced the defects.

### Corrective implementation record

**Affected files:** ADR-001, `docs/design/modules.md`, `docs/phase2/module-contracts.md`, `docs/phase2/database-foundation.md`; Accounts registration service/transaction and persistence adapter; new Wallet API provisioning and lookup contracts; Wallet JPA adapters and `LedgerAccountEntity`; Accounts unit and integration tests and Wallet lookup IT.

**Before:** `Accounts.application/infrastructure -> Wallet.application`; `Wallet.application/infrastructure -> Accounts.api`. The wallet contracts formed the cycle through `AccountId`.

**Partial after:** `Accounts.application/infrastructure -> Wallet.api`; `Wallet.infrastructure -> Wallet.api`. Those APIs accept `UUID` and have no Accounts import. Accounts converts its typed identifier at the boundary. Existing `WalletPort -> Accounts.api` remains unchanged due the shared-contract restriction, so an Accounts/Wallet cycle remains. The required architecture regression test was not retained because it would correctly fail on this unresolved cycle.

Regression coverage was added for all five explicitly expected enum values, registration lookup translation and duplicate behavior, null/empty/whitespace password validation, and rollback after database-flushed wallet and ledger writes. The architecture regression test remains blocked by F-23-02.

**Verification:** Final `git diff --check` completed without whitespace errors. `.\mvnw.cmd -B clean verify` could not start: `JAVA_HOME` is unset and no Java executable was found in checked locations. The first `git fetch origin develop` attempt was denied writing `.git/FETCH_HEAD`; an approved elevated retry fetched `develop` to `FETCH_HEAD`. No isolated checkout was completed, so latest-origin compatibility remains unverified. Unit, integration, and architecture tests remain unverified. F-23-02 remains blocked by the unapproved WalletPort contract dependency. No test success is claimed.

**Human review status:** Ahmed's re-review remains pending. Sama has not approved publication. No commit, push, merge, or GitHub review was performed.

### PR #23 corrective prompt

<a id="pr-23-corrective-prompt"></a>

<details>
<summary>Exact prompt supplied on 9 December 2026</summary>

```text
# PayLink PR #23 — Team Code Review Corrections

You are working as Sama Sayed on the `feature/accounts-auth` branch for PayLink PR #23.

The team code review identified six findings. Ahmed has decided to accept the current credential ownership design and requires corrections for the remaining five findings.

Inspect the current implementation, previous conversation history, approved architecture decisions, shared contracts, and existing tests before making changes.

## 1. F-23-01 — Credential Ownership: Accepted Design Decision

Do not move credential persistence or password hashing into a separate Authentication module.

Ahmed has decided that keeping credential management within Accounts is acceptable for the current project scope, avoiding unnecessary architectural complexity.

- Preserve the existing credential entity, repository, and hashing implementation.
- Document this decision and its rationale in the existing architecture decision documentation.
- Identify and reconcile any directly conflicting ownership documentation.
- Do not change unrelated architectural decisions or public contracts.
- Record F-23-01 as an accepted design decision, not as a technical defect fixed through code changes.
- Do not claim TA or instructor approval.

## 2. F-23-02 — Circular Dependency

The previous implementation introduced an Accounts → Wallet → Accounts circular dependency.

Accounts imports `PersonalWalletProvisioner` and `PersonalWalletLookup` from `wallet.application`, while these Wallet interfaces depend on `AccountPort.AccountId`.

Required corrections:

- Move the existing Wallet provisioning and lookup interfaces into `wallet.api`.
- Remove Wallet's dependency on `AccountPort.AccountId`.
- Prefer using `UUID` across this boundary if compatible with existing contracts.
- Preserve the typed `AccountId` internally within Accounts.
- Update implementations, callers, imports, and affected tests.
- Preserve the existing `AccountPort` public contract, including `personalWalletId`.
- Preserve admission locking and caller transaction semantics.
- Preserve atomic account, credential, wallet, and ledger provisioning.
- Verify that no remaining dependency path creates an Accounts/Wallet cycle.
- Add a minimal architecture regression test that detects circular module dependencies and unauthorized cross-module imports.
- Reuse existing architecture-testing tools where possible.

Avoid introducing new modules, unnecessary abstractions, or a Shared Kernel merely to solve this issue.

## 3. F-23-03 — Incomplete Ledger Kind Mapping

The current `LedgerAccountEntity.Kind` enum supports only:

- `AVAILABLE`
- `HELD`

However, the existing Flyway V2 schema also supports:

- `CARD_CLEARING`
- `BILLER_PAYABLE`
- `FEE_INCOME`

Required corrections:

- Inspect the authoritative Flyway schema.
- Update the Java enum to support every existing schema-defined ledger account kind.
- Preserve compatibility with existing database rows.
- Do not modify Flyway migrations.
- Add a real PostgreSQL integration test that persists or seeds and loads every supported ledger account kind.

## 4. F-23-04 — Inconsistent Persistence Error Handling

The initial `existsByNormalizedPhone` lookup in `AccountRegistrationService` occurs outside the persistence-exception translation block.

Required corrections:

- Apply consistent persistence-exception translation to the initial database lookup.
- Translate database-access failures into the existing `PERSISTENCE_FAILURE` registration error.
- Preserve `DUPLICATE_PHONE` behavior.
- Preserve the PostgreSQL unique constraint and existing duplicate-phone race handling.
- Do not expose internal database error details through the public error contract.
- Avoid broad exception handling that incorrectly translates unrelated business or programming errors.
- Add regression tests for initial lookup failures and existing duplicate-phone behavior.

## 5. F-23-05 — Whitespace-Only Password Validation

The current validation uses `isEmpty()`, which allows passwords containing only whitespace.

Required corrections:

- Reject null, empty, and whitespace-only passwords.
- Use `isBlank()` or an equivalent appropriate validation.
- Do not silently trim or modify valid passwords.
- Preserve Argon2id hashing.
- Do not introduce additional password policies that have not been approved.
- Add parameterized tests covering null, empty, spaces-only, tab-only, and newline-only passwords.
- Verify that invalid registration requests return `INVALID_INPUT` and do not persist any account, credential, wallet, or ledger records.

## 6. F-23-06 — Insufficient Transaction Rollback Coverage

The existing rollback test fails during credential insertion, before Wallet provisioning begins.

Consequently, it does not prove that already-written Wallet and Ledger records are rolled back.

Required corrections:

- Add a deterministic late-failure integration test using real PostgreSQL.
- Trigger the failure after Wallet and at least one Ledger record have actually been written, or immediately after completed Wallet provisioning.
- Ensure the test genuinely exercises persisted database writes within the registration transaction, rather than only unflushed in-memory entities.
- Verify that the failure rolls back all associated records:
  - Account
  - Credential
  - Wallet
  - Ledger accounts
- Preserve the existing transaction boundaries.
- Do not introduce `REQUIRES_NEW` or independent transactions that break registration atomicity.
- Retain the existing early-failure rollback coverage where useful.
- Do not add artificial production-only failure hooks merely to support the test.

## 7. Strict Scope Restrictions

- Fix only F-23-02 through F-23-06.
- Preserve the accepted credential ownership design from F-23-01.
- Do not modify Flyway migrations or database schemas.
- Do not modify existing shared public contracts without explicit team approval.
- Do not modify Ahmed's Fraud or Payment implementations.
- Do not implement deferred Authentication, Wallet financial operations, or unrelated features.
- Avoid unnecessary abstractions, dependencies, and architectural redesign.
- Preserve existing business behavior except for the explicitly requested corrections.
- Do not weaken, delete, or bypass existing tests to obtain a successful build.

If any correction requires an approved shared contract change or unrelated implementation changes, stop and report the blocker before proceeding.

## 8. Verification

After implementing the corrections:

1. Run all affected Accounts and Wallet unit and integration tests.
2. Run the architecture regression tests.
3. Run `.\mvnw.cmd -B clean verify`.
4. Verify compatibility with the latest `origin/develop` in an isolated checkout.
5. Confirm that the Accounts/Wallet circular dependency has been eliminated.
6. Confirm that all schema-supported ledger kinds can be loaded successfully.
7. Confirm consistent registration error translation.
8. Confirm rejection of whitespace-only passwords.
9. Confirm complete rollback after actual Wallet and Ledger writes.
10. Run `git diff --check` and inspect the complete diff for unintended changes.

Report actual results, including failures and environmental blockers. Do not fabricate successful verification.

## 9. Mandatory Prompt Log Documentation

Locate the existing project Prompt Log file and follow its established format.

Review the earlier messages in this same Codex conversation to retrieve the original prompt or prompts responsible for the implementation reviewed in PR #23.

Document the complete AI-assisted development, review, and correction history.

### Original implementation

- Author: Sama Sayed.
- Related PR: #23.
- Retrieve and record the exact original prompt or prompts verbatim.
- Summarize the original AI responses, implemented functionality, design decisions, and reported test results.
- Identify the actual mistakes introduced by the original AI-assisted implementation.
- Explain why the original successful automated tests did not detect all review findings.

### Team review and human decisions

Record that Ahmed led the team code review with AI assistance.

Document all six findings and their dispositions:

- F-23-01: Accepted existing credential ownership design to avoid unnecessary architectural complexity.
- F-23-02: Circular dependency and unauthorized cross-module imports.
- F-23-03: Incomplete ledger enum mapping.
- F-23-04: Inconsistent persistence error translation.
- F-23-05: Acceptance of whitespace-only passwords.
- F-23-06: Insufficient late-failure rollback testing.

Clearly distinguish the accepted architectural decision in F-23-01 from the five defects requiring correction.

### Corrective implementation

- Record this complete corrective prompt verbatim.
- Summarize the actual corrective AI response.
- Document the root cause and implemented correction for each of the five findings.
- Include the before/after module dependency graph.
- Record affected files.
- Record actual verification commands and test results.
- Explain how the new regression tests prevent the identified issues from recurring.
- Record the current human review and approval status.

If an original prompt is already recorded, reference its existing entry rather than unnecessarily duplicating it.

If an original prompt is missing from the Prompt Log, retrieve it from the earlier conversation and record it verbatim.

Do not invent, reconstruct, or paraphrase historical prompts. If any original prompt is genuinely inaccessible, explicitly document that limitation.

Preserve existing historical entries.

Explicitly acknowledge verified AI-generated mistakes and their corrections. Do not attribute a mistake to AI without supporting conversation evidence.

Do not conceal failed tests or claim successful corrections before verification.

## 10. Final Report

Return:

- Summary of all six findings and their final dispositions.
- Root cause and implemented correction for each fixed finding.
- Changed files.
- Before/after module dependency graph.
- Architecture decision documentation updated for F-23-01.
- Unit, integration, architecture, and full verification test results.
- Compatibility results against the latest `origin/develop`.
- Prompt Log file path.
- Original prompts retrieved and recorded.
- Original and corrective AI response summaries recorded.
- Remaining blockers, if any.
- Final Git status.

Do not commit, push, merge, or submit a GitHub review until Sama explicitly approves the changes.

Final approval of PR #23 remains subject to Ahmed's human re-review.
```

</details>

### Final verification update - 2026-12-09

The earlier corrective run recorded in this PR #23 entry could not start because Java was unavailable in that session. This follow-up records the later authorized execution; both results are retained as separate historical events.

- Environment: Temurin Java `27.0.1.1`; Maven Wrapper `3.10.1`; Docker Engine `29.10.1` on Docker Desktop `desktop-linux`. `docker info` succeeded with Docker access; `docker compose up -d db` reported `paylink-db` healthy. The test process excluded a malformed inherited XAMPP PATH item and set `DOCKER_HOST=npipe:////./pipe/dockerDesktopLinuxEngine` to use the active Docker Desktop context.
- `mvnw.cmd -B clean verify` completed with **BUILD SUCCESS** on Java 27. Surefire: 161 tests, zero failures/errors/skips. Failsafe: 56 PostgreSQL integration tests, zero failures/errors/skips, using Testcontainers PostgreSQL 17.12. Checkstyle completed with zero violations.
- No dedicated architecture regression test exists in `src/test` and none ran. The Accounts/Wallet cycle remains under F-23-02 because the existing `WalletPort` contract imports `AccountPort.AccountId`; that shared public contract was not changed. No claim is made that all six findings are resolved.
- Final pre-commit `git diff --check` passed. The reviewed changes contain no Fraud or Payments files, no `WalletPort` change, and no temporary Maven cache, report, or local environment file. Commit and publication were pending at the time of this entry; no merge, approval, or GitHub review was performed.

### Authorized completion and final verification update - 2026-12-09

The verbatim completion prompt is preserved at `docs/phase2/prompts/f23-02-wallet-contract-completion.txt`. The response inspected the existing PR correction, removed `AccountPort.AccountId` from the Wallet API, updated the Payment-to-Wallet boundary conversion, strengthened contract regression tests, documented the dependency boundary, and rechecked the prior F-23-03 through F-23-06 corrections. The exact original PR #23 implementation prompt and original AI response are still inaccessible in this session; the limitation and reasons above remain applicable. No prompt, response, or original test result was reconstructed.

Finding dispositions after this completion:

- **F-23-01 — accepted architectural decision:** keep credential persistence and hashing in Accounts for current scope. The rationale remains documented in `docs/adr/ADR-001-architecture-style.md`; no code change reopens this decision.
- **F-23-02 — corrected:** `WalletPort.HoldCommand.payerId` and `CommissionPosting.agentPayerId` are validated UUID scalars. Wallet API has no Accounts import. Payment unwraps the trusted actor's Accounts-owned ID only at the call boundary. The regression test asserts the record component types and validates null/nil and actor mismatch behavior.
- **F-23-03 — corrected and reverified:** the Java ledger enum covers all five schema-supported kinds; existing integration coverage persists them all.
- **F-23-04 — corrected and reverified:** initial lookup failures are translated to the registration persistence error without exposing the cause; the application tests cover the path.
- **F-23-05 — corrected and reverified:** blank-only passwords are rejected using `isBlank`, with null, empty, and whitespace cases covered.
- **F-23-06 — corrected and reverified:** PostgreSQL integration coverage triggers a late failure after Wallet and Ledger writes and verifies rollback of registration rows.

Dependency boundary before and after this completion (arrows are compile-time imports):

```text
Before: Wallet API -> Accounts API (AccountPort.AccountId)
        Payment -> Accounts API and Wallet API
After:  Wallet API -> shared scalar UUID contract only
        Payment -> Accounts API and Wallet API; converts AccountId.value() at the Wallet boundary
```

The available original review history describes the earlier mistakes and missing coverage, but does not identify their author. Therefore the log records them as observed defects and does not assert that the inaccessible original AI implementation introduced them. The earlier successful test invocation also cannot be reconstructed; the review gaps are consistent with the missing regressions listed above.

Actual verification for this completion in the isolated `feature/accounts-auth` worktree:

- Red/green regression check: `WalletAndFeesContractTests` first failed on the expected `AccountId` versus actual `UUID` contract assertion before implementation; after implementation, 5 tests passed with zero failures/errors/skips.
- `MAVEN_ARGS=-Dmaven.repo.local=<local Maven repository> .\mvnw.cmd -B clean verify`: **BUILD SUCCESS** on Windows, Surefire 162 tests and Failsafe 56 integration tests, all with zero failures/errors/skips. Failsafe used Testcontainers PostgreSQL 17.12. Checkstyle reported zero violations. JaCoCo aggregate counters: 3,048/3,316 instructions, 128/144 branches, and 577/632 lines covered. The process-local Maven repository argument was needed because the default Maven cache path was inaccessible in that environment.
- `git diff --check`: passed on the final patch before staging; the staged patch was also checked before commit.
- Static boundary inspection: no `com.paylink.paylink.accounts` import remains in `wallet/api/WalletPort.java`.
- No dedicated architecture regression test exists in `src/test`; none is claimed. The source-level dependency check confirms the specific Accounts-to-Wallet cycle from F-23-02 is removed. Latest `origin/develop` was not merged into or rebased onto the PR branch; no mergeability claim is made.
- The authorized corrective commit was pushed to the existing `origin/feature/accounts-auth` branch. PR #23 was not merged and remains open, pending Ahmed's human re-review.

## F-23-01 — eliminate circular module dependency

Before: `Accounts → Wallet` through personal wallet provisioning/lookup, `Wallet → Auth` through trusted actor command DTOs, and `Auth → Accounts` because `ActorContext` imported `AccountPort.AccountId` and `AccountRole`. These edges formed `Accounts → Wallet → Auth → Accounts`.

Correction: move the strong account ID and role types to `shared.AccountIdentity`; keep AccountId typed in `AccountPort`, `ActorContext`, Wallet commands, provisioning/lookup, Payment and Fraud contracts. UUID conversion remains at Wallet persistence. This removes `Auth → Accounts` while retaining the necessary `Accounts → Wallet` and `Wallet → Auth` contracts.

Added an import-scanning production module-cycle regression test and updated affected contract consumers, including Payment and Audit. No registration transaction, credential handling, wallet creation, payer lock or mandatory transaction behavior was changed. `mvnw -B clean verify` passed in the PR worktree: Surefire 163 tests and Failsafe 56 PostgreSQL 17.12 tests, all with zero failures, errors or skips; Checkstyle reported zero violations. JaCoCo: 3,048/3,316 instructions, 128/144 branches, 577/632 lines. `git diff --check` passed.

## PR #23 integration correction F-INT-02

On 11 December 2026 Ahmed synchronized Sama's Accounts branch with the current `develop` at `12e7806e`. The merged Fraud policy test uses the canonical `shared.AccountIdentity.AccountId` and `AccountRole`. This migration preserves Sama's cycle correction and the original registration, Wallet provisioning and payer-lock behavior. The synchronization combines both parents' contract wording and retains the original Accounts and Fraud prompt history.

PR #27 owns its additional configuration tests. Its standalone branch still targets the pre-Accounts contract. After #23 merges, synchronize #27 and migrate any remaining legacy identity imports in its two Fraud tests before publishing the refresh.

The synchronized Accounts checkout passed `.\mvnw.cmd clean verify` with exit 0: 206 Surefire and 71 PostgreSQL Failsafe tests, zero failures, errors, skips, or Checkstyle violations. JaCoCo covered 779/856 lines and 187/216 branches. Architecture, registration and Wallet rollback, real admission locking, and the migrated Fraud policy tests ran in that build.

## 2026-12-13 — separated manual Accounts block management

Reconstructed the manual block lifecycle on `feature/accounts-block-management`, based on cached `origin/develop` SHA `6913561f01a44fc9159967431b4da3b66f272bab`. This branch owns Support-authorized manual creation/history/selected lifting, V7 block metadata and history indexing, and manual block unit/PostgreSQL coverage. The service contains no velocity creation or Payment/Fraud coordination; those belong to the dependent velocity branch. Updated V7 migration expectations in the schema, Payment, and Fraud persistence suites. The branch was created locally because the required fetch retry could not reach GitHub; it is not approved for publication until the remote base is refreshed. Backup: `backup/paylink-combined-implementation-2026-12-13` plus the verified archive at `C:\University-Projects\PayLink-Combined-Backup-20261213.zip`. No push or PR was created.

## 2026-12-13 — Wallet ledger posting foundation

Built `feature/wallet-ledger-posting` on the manual Accounts branch. V8 persists hold biller/principal/fee metadata and backfills legacy holds; the JPA adapter implements ledger-derived balances, holds, capture, release, and commission awards. Commission is included because it is already a required `WalletPort` operation, and leaving it unimplemented prevents a usable Wallet adapter. The migration seeds `FEE_INCOME`; the later card-credit branch owns `CARD_CLEARING` and card top-up behavior. Added PostgreSQL integration coverage for hold/capture/release, insufficient funds, replay, balanced capture/commission lines, and once-only awards. `MAVEN_ARGS='-Dmaven.repo.local=C:\University-Projects\PayLink-maven-cache-20261212\repository' .\mvnw.cmd -B clean verify` passed: 261 Surefire tests and 125 PostgreSQL Failsafe tests, all with zero failures/errors/skips; Checkstyle reported zero violations. The first build exposed an incorrect test balance expectation after capture, which was corrected before the successful full build. No remote write was performed.

## 2026-12-13 — Wallet confirmed-card credit

Built `feature/wallet-card-credit` on `feature/wallet-ledger-posting`. Added `V9__card_clearing_account.sql`, the confirmed-card Wallet command and replay-safe balanced posting, and PostgreSQL tests for the successful credit, replay, changed-material conflict, role rejection, owner mismatch, and audit. `CARD_CLEARING` is not seeded by V8. Provider authorization, charging, callbacks and reconciliation are outside this adapter slice. `MAVEN_ARGS='-Dmaven.repo.local=C:\University-Projects\PayLink-maven-cache-20261212\repository' .\mvnw.cmd -B clean verify` passed: 261 Surefire tests and 127 PostgreSQL Failsafe tests, all with zero failures/errors/skips; Checkstyle reported zero violations. The updated ownership assertion also passed in a focused `WalletCardCreditIT` rerun. No remote write was performed.

## 2026-12-13 — Agent cash wallet transfer

Built `feature/wallet-cash-topup` on `feature/wallet-card-credit`. Added the Accounts role-validation service and Wallet cash-transfer command/posting using V2 top-up storage. The posting locks the source and destination wallets in stable ID order, checks available funds after locking, and writes balanced ledger lines plus an audit fact in one transaction. PostgreSQL tests cover matching replay, changed-material conflict, persisted role rejection, insufficient funds, audit, and concurrent spending. No migration was required. `MAVEN_ARGS='-Dmaven.repo.local=C:\University-Projects\PayLink-maven-cache-20261212\repository' .\mvnw.cmd -B clean verify` passed: 261 Surefire tests and 130 PostgreSQL Failsafe tests, all with zero failures/errors/skips; Checkstyle reported zero violations. No remote write was performed.
## PR #28 review findings F-28-01 to F-28-03

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
| --- | --- | --- | --- | --- | --- | --- |
| 2026-12-12 | Ahmed | F-28-01 to F-28-03 | OpenAI Codex | Fix the missing ElectroCo status timeout, run the Python mock tests in required CI, repair the broken contract link, verify, and update PR #28. | Reused the approved live-biller timeout for status recovery, added deterministic timeout and configuration regression coverage, made all six Python mock tests required in `Build and Test`, and linked the implemented ElectroCo V1 contract. | Local Java, PostgreSQL, Python and Compose verification passed; hosted CI remains pending. No payment redispatch, state ownership change, subscriber inquiry policy, or unrelated provider scope was introduced. |

## AH-CI-01 - CI quality gates (2026-12-13)

Baseline: origin/develop `97828131a03615025bb93aaf757e2b5f250ad7e6`. Work was performed in the isolated `feature/ci-quality-gates` worktree. The workflow keeps push and pull-request triggers; duplicate executions for the same PR commit remain an intentional documented tradeoff. `Build and Test` remains the required status aggregate. Repository rulesets were read and left unchanged.

Implemented separate `Maven Verify`, `Python Provider Tests`, and `OpenAPI Validation` jobs with an `always()` aggregate that accepts only `success` for every required dependency. Maven invokes `clean verify` once per workflow. JaCoCo checks the explicit catalog, fees, fraud and payments domain packages at `0.700001` (strictly greater than 70%); no domain classes are excluded. AH-CI-02 owns image builds and Compose smoke tests; AH-CI-03 owns approved-main local deployment after runner approval.

Local verification on Java 27.0.1 and PostgreSQL 17.12: Maven `clean verify` passed with 262 Surefire tests and 118 Failsafe integration tests, zero failures/errors/skips, zero Checkstyle violations, generated JaCoCo reports, and passed JAR integrity guards. Domain coverage was 353/366 lines (96.448%). A temporary command-line threshold of `0.999999` failed with JaCoCo reporting 0.964480; the POM remains at `0.700001` and the subsequent full `clean verify` passed.

The provider runner found the ElectroCo V1 suite and all six tests passed. Redocly CLI 2.91.0 accepted the OpenAPI 3.1 document with two visible warnings (missing license and localhost server); AJV 8.20.0, ajv-formats 3.0.1 and js-yaml 4.3.3 passed 150 semantic assertions including 31 request/response examples. A temporary copy missing its required `info` object failed lint. `npm audit` reported zero vulnerabilities. The aggregate helper passed when all jobs succeeded and rejected failure, cancelled, skipped and missing results for each dependency. Workflow YAML parsed and job dependencies/triggers were asserted. actionlint was unavailable in the local environment. `git diff --check` passed.

Hosted GitHub Actions have not run for this branch; no hosted success is claimed. No commit, push, merge, Docker image build, Compose smoke test or deployment was performed.

## AH-CI-01 source review corrections (2026-12-13)

Coverage scope boundary: this gate measures production classes under feature-module `domain` packages. It is not a claim that all business orchestration in application-layer packages is covered.

F-CI-01 adds checkout to the `Build and Test` aggregate before it runs the checked-in dependency-result helper. Its name, three mandatory dependencies, `always()` condition, result rejection rules, triggers, permissions, and existing rulesets are preserved.

F-CI-02 broadens JaCoCo's class include to `com/paylink/paylink/*/domain/*`. JaCoCo 0.8.16 `WildcardMatcher` translates `*` to `.*`, so wildcards span `/`; the pattern includes nested domain subpackages and feature owner modules. The Maven workflow also requires a non-empty `target/jacoco.exec`, a report with domain classes and line counters, and verifies that every reported domain class matches the include. The full JaCoCo report goal logged 118 analyzed classes; the XML contained 32 domain class entries, and all 32 matched the broad include. The JaCoCo check reported a 24-class bundle (classes with executable line data); no class was excluded by package selection. No production domain class is excluded; Surefire and Failsafe share the append-enabled execution data. The mandatory line minimum remains `0.700001`; 80% remains non-mandatory.

F-CI-03 removes exact path-count and Path Item key-count assumptions while preserving the full assertions on the three required Payment operations. Regression evidence covers the current document, an unrelated endpoint and Path Item metadata, a missing required Payment operation, and an incompatible required response.

F-CI-04 executes each discovered provider module in a fresh Python standard-library unittest discovery process and fails for no modules, zero discovered tests, import/discovery errors, or failing tests. Focused regressions exercise each condition plus a passing test. F-CI-05 regenerates no lock entries manually: a clean `npm ci`, `npm ls --all`, `npm run validate`, and `npm audit` are recorded in the corrected source review. `actionlint` availability and structural validation are recorded there.


Final source review verdict (2026-12-13): **APPROVED FOR PR**, subject to final pre-publication checks. Final corrections preserve the full roadmap deliverable constraints, reject provider modules whose discovered tests are all skipped, state the production-domain-package coverage boundary, and keep the required `Build and Test` status. Publication and hosted-run evidence are recorded in the PR and final publication report after verification.


## AH-CI-02 - Docker build and smoke testing (2026-12-13)

Implemented and locally verified AH-CI-02 in isolated branch `feature/ci-docker-smoke`, based on AH-CI-01 commit `de1cfab5ab4201c05f49239821e744d2ef047bf2`. PR #34 remains OPEN and MERGEABLE, targeting `develop` at `2051fa9148a0cec18a85159942f0a303c8bb61a3`. The merged PR list confirms #31-#33 target other feature branches, not `develop`; the current develop head is PR #30's merge. Relative to this branch's parent, its application-code addition is FraudService and its tests. ElectroCo configuration/adapter, Catalog, Fees, Account persistence and prior module work are already present in the AH-CI-01 parent. Because PR #34 has not merged, the explicit merge-order condition is unmet: do not integrate or publish this branch yet. After PR #34 merges, fetch and integrate the resulting current `develop` while preserving that application work. No commit, push, or PR was made for AH-CI-02.

`Maven Verify` builds and validates the Spring Boot JAR once, hashes it, and uploads it. The runtime image consumes that checksum-verified artifact without a second Maven build. The Maven artifact guard checks the exact Docker input for a valid ZIP/CRC, Spring Boot `JarLauncher` manifest, expected `Start-Class`, Boot version, loader and application class paths, nested dependencies, and absence of test fixtures. Docker CI builds the API runtime and available ElectroCo V1 mock, starts a run-scoped Compose project, verifies every versioned SQL migration found in the JAR against the successful version/script rows in PostgreSQL, and checks application/database health, generated OpenAPI, and provider health. Failure diagnostics are uploaded and only that project is removed. `Docker Build and Smoke Test` remains mandatory upstream of the unchanged `Build and Test` status. Triggers, minimal permissions, branch protection, and required context are unchanged.

Final local verification:

- `mvnw.cmd -B clean verify`: BUILD SUCCESS; Surefire 262 and Failsafe 118, zero failures/errors/skips; Checkstyle zero violations. JaCoCo domain gate passed at 0.700001 minimum: 24 classes with executable line data, 96.4481% line and 88.4615% branch coverage. The 32 package-filter class entries and scope limitation are in the final review report; this gate does not represent every application-layer orchestration class.
- `test_maven_report_guard.py`: 9 passed, including valid executable artifact, missing, empty, invalid, non-executable, fixture-contaminated JAR, plus retained coverage/report conditions. The guard passed against the actual generated JAR.
- Flyway guard: 6 tests passed, including all-expected, missing expected migration, failed migration, wrong script, empty production scope, and malformed history. The actual clean Compose PostgreSQL applied all 6 migrations found dynamically in the JAR; each expected version and exact script was found successful. No migration count is hardcoded.
- Provider runner regressions: 6 passed; ElectroCo V1 provider tests: 6 passed. Docker smoke regressions: 4 passed. Aggregate guard accepted all-success and rejected 16 failed/cancelled/skipped/missing job-result cases.
- Clean `npm ci` added 9 packages. Complete pinned Redocly/AJV dependency tree inspected; `npm run validate` passed 152 contract assertions, 31 examples, and OpenAPI positive/negative regressions; `npm audit` found 0 vulnerabilities. Two existing Redocly warnings remain (missing license field and example.com server URL).
- Both runtime images built from the final Maven output. The Java runtime was Temurin 27.0.1.1. Compose services became healthy; Actuator/PostgreSQL health, generated `/v3/api-docs`, and ElectroCo `/health` passed. No payment/business API flow is claimed because this source has no production business controller. Project containers, volume, and network were removed. Container, volume, network inventories and the existing `paylink-api`/`paylink-db` IDs were unchanged.
- Workflow YAML/structure validation passed using lockfile-installed `js-yaml`. `actionlint` is unavailable on PATH; no actionlint success is claimed. `git diff --check` passed.

The workflow was not pushed, so no hosted AH-CI-02 run or hosted success is claimed. AH-CI-03 deployment and other provider mock images remain future work. Existing roadmap deliverables remain intact: 20 REST operations, 10 tables, eight hard cases, simple UI, five genuine pattern refactors, maximum 15-page report, eight-minute demo, AI evidence, and approved final tag. Final disposition: F-CI02-02 and F-CI02-03 locally corrected and verified; F-CI02-01 integration and publication are blocked only by PR #34 still being open, as required.
Kept PR #37 (#37) in draft after checking the authoritative `requirements.md`: AQ-10 remains “Open — ask TA” and AQ-14 remains partly unresolved for daily-limit calculation. The 13 December team authorization approves the selected technical behavior but cannot supply instructor answers. Updated the existing PR description with the team choices, verification totals and exact external clarification. PR #37 still targets the unmerged Accounts branch; no retarget or duplicate PR was created. Both PRs remain unmerged.
| 2026-12-13 | Ahmed | AH-008 Persistent Concurrent Idempotency | OpenAI Codex | [Original implementation prompt](#ah-008-persistent-concurrent-idempotency-prompt) | Implemented transaction-owned persistent admission with payer/key replay and conflict resolution, QuoteId request intent, a public `PayResult` disposition, Account row locking and PostgreSQL concurrency tests. The old synchronous in-memory `PaymentApplication` is now explicitly an unregistered test harness. | Latest `origin/develop` baseline: `97828131a03615025bb93aaf757e2b5f250ad7e6`. RED was demonstrated by the new PostgreSQL test failing on the unimplemented admission stub; GREEN and final `clean verify` passed with 262 Surefire and 133 PostgreSQL Failsafe tests, zero failures/errors/skips, and zero Checkstyle violations. No commit, push or merge. AH-011 composition and full operational `PaymentUseCases` remain required. |
| 2026-12-13 | Ahmed | AH-008 Final Source Review Corrections (F-008-01–05) | OpenAI Codex | Correct the admission commit guard, preserve new-admission context, inject deterministic time, add PostgreSQL regression tests, document the READ COMMITTED assumption and remove the duplicate AH-008 log entry. | Restricts admission commit to FUNDS_HELD/REJECTED and validates ordered, contiguous, continuous, state-machine-legal history; returns typed new or replay context; captures one injected-clock instant after the payer lock; adds exact-expiry, context, replay-no-lock and commit-guard regressions. | Initial focused attempt exposed one fixed-clock fixture error (1 error, corrected by aligning quote expiry to the fixture clock). Focused rerun: 7 unit and 53 PostgreSQL tests passed, zero failures/errors/skips. Full `clean verify`: 262 Surefire and 140 Failsafe tests, zero failures/errors/skips, Checkstyle 0. JaCoCo aggregate: 5,758/6,253 instructions, 1,175/1,283 lines, 317/382 branches. `git diff --check` passed. HC-01 financial/provider idempotency remains unverified; guard does not prove posting or Audit. No commit, push, merge, migration or dependency change. |

## AH-008 Persistent Concurrent Idempotency prompt

<details>
<summary>Original prompt, 13 December 2026</summary>

````text
# PayLink — AH-008: Implement Persistent Concurrent Idempotency

Act as a senior Java backend engineer. Implement AH-008 using the existing Spring Boot, JPA, PostgreSQL and modular monolith architecture.

This is an implementation task, not another design or planning task.

## 1. Prepare the repository

Main repository:
D:/Projects/PayLink

Approved decision documentation worktree:
D:/Projects/PayLink-payment-api-contracts

Implementation branch:
feature/payment-concurrent-idempotency

Fetch origin and inspect the latest origin/develop, existing branches, worktrees and working-tree changes.

Use the latest origin/develop as the implementation baseline.

If isolation is needed, use:
D:/Projects/PayLink-payment-concurrent-idempotency

Never create a worktree inside target or another build-output directory.

Preserve all existing work.

Read Ahmed's eight approved decisions from the documentation branch if they have not yet been merged.

Do not copy unrelated documentation changes into this implementation branch.

## 2. Inspect existing implementation

Inspect:

- PaymentUseCases
- PaymentApplication
- PaymentEntity
- PaymentRepository
- PaymentQuoteEntity
- PaymentQuoteRepository
- PaymentStatusHistoryEntity
- PaymentStatusHistoryRepository
- PaymentStateMachine
- AccountPort and its production implementation
- ActorContext
- Existing payment persistence and idempotency tests
- V5 and V6 migrations
- D21, D27 and D40
- Planned Payment OpenAPI contracts

Use the actual current source as the implementation baseline.

Reuse existing classes and mechanisms wherever appropriate.

## 3. Implement persistent idempotency

The idempotency scope is:

(payer_account_id, idempotency_key)

Use the immutable accepted QuoteId as the request-intent discriminator.

Ahmed has approved this approach for the current QuoteId-only PayCommand.

Do not implement SHA-256 request fingerprinting unless an authoritative requirement mandates it.

Preserve existing fingerprint columns and applied migrations.

Required behavior:

- Same payer, same key, same QuoteId: return the existing payment and its current state.
- Same payer, same key, different QuoteId: IDEMPOTENCY_CONFLICT.
- Different payers can independently reuse the same key.
- Different keys represent new requests subject to normal admission rules.

Derive payer identity from trusted ActorContext.

Enforce the existing authorized payer roles.

Never trust client-supplied payer identity or wallet ownership.

## 4. Implement concurrency protection

Use the existing AccountPort admission lock and PostgreSQL unique constraint.

Required sequence:

1. Authenticate and authorize the payer.
2. Check for an existing payment using payer and idempotency key.
3. Resolve replay or conflict immediately if found.
4. For a new request, acquire the payer admission lock inside the caller-owned transaction.
5. Recheck the idempotency scope after acquiring the lock.
6. Resolve replay or conflict if another transaction has created the payment.
7. Reject new admission if the account is actively blocked.
8. Validate quote existence, ownership and expiration.
9. Resolve the authoritative payer wallet.
10. Prepare or persist the new payment and initial status history within the admission transaction.

The existing database unique constraint remains the final invariant.

Do not use synchronized blocks or JVM-local locks as the concurrency guarantee.

Do not use Redis.

Do not continue using a rollback-only transaction after a database constraint violation.

If recovery is necessary, perform it in a valid transaction after rollback.

## 5. Preserve replay semantics

An identical replay must not:

- Revalidate quote expiration.
- Fail because of a subsequently applied account block.
- Record another fraud attempt.
- Create another payment.
- Hold, capture or release funds.
- Submit another provider request.
- Append duplicate payment history or audit facts.

Return the existing payment's current state.

A new request from an actively blocked payer must create no payment, attempt, hold or provider submission.

## 6. Transaction boundaries

Make AH-008 composable with AH-011.

The future admission transaction must include the applicable:

- Payment creation.
- Fraud attempt recording.
- Exposure checks.
- Fraud decisions.
- Account block effects.
- Wallet hold.
- Payment transitions.
- Audit facts.

Do not implement these additional modules in AH-008.

Do not introduce a standalone committed INITIATED payment that can become stranded before financial admission.

A technical failure must allow the caller to roll back the entire new admission.

Never perform provider HTTP calls while account or wallet locks are held.

Do not expose an incomplete admission flow as a fully operational PaymentUseCases implementation.

## 7. Creation-versus-replay disposition

Expose a reliable distinction between:

- Newly created logical payment.
- Identical replay.

The REST layer will later use this distinction for HTTP 201 versus HTTP 200.

Prefer the smallest internal contract necessary.

If a public PaymentUseCases signature change is necessary, report the exact proposed signature and consumer impact for approval before changing that shared contract.

Continue independent implementation work where safe.

## 8. Test-driven development

Use genuine RED, GREEN and REFACTOR stages.

Add tests covering:

1. Valid new admission.
2. Sequential identical replay.
3. Same payer and key with a different quote.
4. Different payers reusing the same key.
5. Concurrent identical requests converging on one payment.
6. Concurrent conflicting requests.
7. Replay after quote expiration.
8. Replay after account block.
9. New request from an actively blocked account.
10. Missing quote.
11. Quote owned by another payer.
12. Expired quote.
13. Missing authoritative wallet.
14. Rollback leaving no orphan payment or initial history.
15. Successful retry after rollback.
16. Creation-versus-replay disposition.
17. No repeated side effects on replay.
18. Database uniqueness enforcement.
19. Preservation of existing payment state-machine behavior.

Use real PostgreSQL integration tests for persistence and concurrency.

Use independent transactions and controlled thread synchronization.

Do not rely on timing sleeps alone to prove concurrency.

Verify that concurrent test failures cannot be silently swallowed.

Record actual RED failures and GREEN results.

## 9. Scope restrictions

Do not implement:

- FraudService.
- Wallet ledger posting.
- Provider submission.
- REST controllers.
- Notifications.
- Reconciliation.
- RabbitMQ.
- Outbox.
- Redis.
- A new idempotency table.

Do not modify applied V1–V6 migrations.

Do not access Accounts-owned repositories or tables directly from Payments production code.

Do not add unnecessary dependencies or abstractions.

## 10. Validation

Run:

- Focused AH-008 tests.
- Existing payment tests.
- PostgreSQL persistence and concurrency tests.
- Architecture tests.
- Contract tests.
- Full Maven clean verify from a safe worktree.
- Checkstyle.
- JaCoCo.
- git diff --check.

Report actual test counts, failures, errors, skips and coverage.

Report Docker or Testcontainers blockers explicitly.

Do not claim successful integration verification if the tests were not executed.

## 11. Documentation

Update only relevant implementation status, traceability, contract and prompt-log entries.

Preserve all approved decisions.

The original Student Brief PDF was unavailable during the latest documentation review. Preserve this limitation and stop if available authoritative evidence contradicts the approved request identity strategy.

Do not claim teammate or instructor approval.

## 12. Deliverables

Create the review report outside the repository:

D:/Projects/PayLink-AH-008-Implementation-Review.md

Include:

- Exact baseline SHA and branch.
- Files inspected.
- Complete changed production source.
- Complete changed tests.
- Transaction and locking behavior.
- Replay and conflict behavior.
- RED/GREEN/REFACTOR evidence.
- Full validation results.
- Coverage.
- Complete Git diff.
- Remaining limitations.
- Integration requirements for AH-010E and AH-011.
- Final Git status.

Do not commit, push or merge until the implementation is reviewed.

Implement now. Do not return another roadmap instead of implementation.

Finish with:

AH-008 — READY FOR SOURCE REVIEW
````

</details>

## AH-CI-03 continuous deployment and safe rollback - initial implementation snapshot (2026-12-17)

**Historical snapshot:** this entry records the first implementation pass before the later fast-forward and source-review corrections. Its baseline SHA and test counts below are historical. The final baseline and corrected counts are in the following source-review corrections entry. Both public deployment entry points are hard-disabled; no runner was activated and no live deployment was ready or performed.

The initial implementation was based on fetched `origin/develop` SHA `22762feb77be65e78496e627f3351fd064e3dd69`. Existing five verification jobs and the required `Build and Test` context remain. The Docker job exports the exact image IDs that passed smoke; a later publish job waits for the aggregate, pushes commit-SHA tags with overwrite refusal, and records GHCR digests. The initial design proposed approved-main deployment and manual operations with a protected environment and isolated runner label; both public workflow paths are now hard-disabled pending a private, workflow-restricted controller. No runner, branch rule, hosted release, or external environment was changed.

The deployment helper tracks immutable app/provider identities and migration hashes in atomic external state, serializes with a host file lock, verifies app/provider readiness plus successful Flyway rows, and keeps PostgreSQL data outside checkout. Automatic and manual application rollback are blocked when migration inventories differ or are unknown. Controlled candidate failure retains a failed workflow result even when the previous app is healthy again. Diagnostics redact common credentials and contact identifiers.

Genuine regression evidence: `python scripts/deploy/test_release.py ReleaseTests.test_manual_rollback_blocks_when_database_migration_inventory_changed -v` failed before the manual schema guard (`DeployError not raised`) and passed after it. Final helper suite: 13 tests passed. Existing CI helper tests: 28 passed; report-guard tests: 9 passed; Flyway-guard tests: 7 passed; provider-runner regressions: 6 passed; ElectroCo mock tests: 6 passed.

Full `mvnw.cmd -B clean verify` passed: 332 Surefire and 200 Failsafe/PostgreSQL tests, zero failures/errors/skips, coverage gate passed (193 total analyzed classes; 36 domain-gated classes), and Checkstyle reported zero violations. One deprecated API and repository metadata/certificate warnings were emitted; Maven completed successfully. Clean `npm ci` succeeded, OpenAPI validation passed 152 contract assertions and all three positive/negative validator regressions, and `npm audit` found zero vulnerabilities. Redocly reported two existing document warnings (missing `info.license`; server URL uses example.com). Actionlint is unavailable; all workflow YAML parsed and deployment Compose config resolved. `git diff --check` passed.

Real Docker 29.9.3 / Compose 5.7.0 isolated scenarios passed: initial release; a distinct SHA upgrade; failed candidate followed by restoration of the exact prior image identity while reporting failure; synthetic PostgreSQL data preserved across upgrade and rollback; and actual synthetic V12 migration followed by blocked rollback with database marker/data preserved. Test-owned containers, bind data, and candidate image tags were cleaned; pre-existing named volumes and images were not modified.

The original Student Brief PDF was not available in this worktree or Downloads; checked-in requirements, D42/D45, ADR-005, roadmap, CI, Compose, and migrations were inspected. Repository is public; active main/develop rulesets require PR review and `Build and Test`; no Actions runner is registered. Administrator approval/isolation, `paylink-production` environment reviewer setup, and external host configuration remain required. No live GHCR publication or hosted deployment is claimed. The final report is `D:/Projects/PayLink-AH-CI-03-Deployment-Review.md`. No stage, commit, push, PR, or merge.


## AH-CI-03 source review corrections (2026-12-17)

Source review returned CHANGES REQUIRED. The GHCR publisher now tags each exact smoke-tested local image before publication, distinguishes explicit missing-manifest responses from authentication, network, and unknown inspection failures, verifies the pushed config and registry manifest digest, refuses a different existing SHA-tag image, and serializes publisher jobs. Publication behavior has standard-library mocked regressions; registry publication itself remains unverified because no hosted GHCR write was performed.

Deployment manifests now carry source-file SHA-256 and Flyway's signed CRC32 checksums as separate fields. The deployment helper queries persistent PostgreSQL before a candidate update, before automatic restoration, before manual rollback, and after a restored release. It requires an exact set of version/script/success/type/checksum rows; unknown or failed state, additional migrations, missing rows, or checksum drift blocks changes. Failed and interrupted attempts are retained, and diagnostic errors cannot bypass rollback checks or replace the original deployment failure.

The real Docker scenario now selects a synthetic migration version above the current production maximum and uses unique temporary table names. It exercises a later manual rollback to release A after a failed migration candidate, checks exact live Flyway rows and preserves synthetic data. The publisher helper is checked out explicitly in its job, the verified JAR artifact is consumed at target/paylink-0.0.1-SNAPSHOT.jar, temporary deployment images are removed only when created by the scenario, and Linux cleanup returns bind-directory ownership to the runner before temporary-directory removal.

No runner was registered. Since PayLink is public, both public self-hosted deployment jobs are explicitly disabled. Documentation now requires a separate private controller and runner group restricted to its exact protected workflow/ref; runner labels and environment review are not treated as an isolation boundary. The required Build and Test name and dependencies remain unchanged.

Review findings and current verification are recorded in D:/Projects/PayLink-AH-CI-03-Deployment-Review.md. No stage, commit, push, PR, runner, environment, ruleset, credential, or live deployment was created or changed.

Final source-review verification was rerun after fast-forwarding `origin/develop` to `99e4a2c5025ae175bc585729c48ec175790c5e1c`. The PostgreSQL Compose healthcheck now requires a query against the configured database; this fixed a real isolated-run failure where `pg_isready` reported the temporary initialization server ready before database creation. Full `mvnw.cmd -B clean verify` passed (332 Surefire, 201 PostgreSQL/Failsafe; no failures/errors/skips; JaCoCo 193 total and 36 domain-gated classes; Checkstyle 0). CI helper tests 28/28, deployment and publication behavior tests 19/19, provider runner regressions 6/6, provider mock tests 6/6, clean npm install/validation/audit passed with 0 vulnerabilities, and workflow structure plus 35 embedded shell blocks passed. Isolated Docker CI smoke passed. Real Docker deployment scenarios passed initial deploy, compatible upgrade, data retention, safe same-schema rollback, migration-after-failure detection, and blocking of later manual rollback. A deliberate verifier bypass produced the expected RED (`1 != 0` because manual rollback incorrectly succeeded); the unmodified live-history regression then passed GREEN. `git diff --check` passed. Actionlint remains unavailable; no hosted GHCR publication or live deployment is claimed. The full corrected report retains the original deliverable limits, including the 15-page report, eight-minute demo, five pattern refactors, AI evidence, approved final tag, and VM-versus-managed-service comparison.


## AH-CI-03 final PR prepublication verification - publication paused (2026-12-17)

A fresh fetch confirmed `origin/develop` remained `99e4a2c5025ae175bc585729c48ec175790c5e1c`; there were no new commits to integrate. Final Maven clean verify passed (332 Surefire, 201 PostgreSQL/Failsafe; no failures/errors/skips; JaCoCo 193 total classes and 36 domain-gated classes; Checkstyle 0). CI helper tests passed 28/28; deployment/publication helpers 19/19; provider runner regressions 6/6; provider mock tests 6/6; clean npm install, OpenAPI validation and audit passed with 0 vulnerabilities and 152 contract assertions. Workflow parsing and all 35 embedded shell blocks passed. Docker CI smoke passed using the fresh Maven artifact and verified all 11 packaged migrations.

The complete real Docker deployment suite did not pass on this final rerun. `scripts/deploy/test_deployment_docker.py` failed at the broken same-schema candidate assertion (line 187): `deploy_local(release_c, 60)` returned success (0) instead of the expected failed candidate (1). The scenario stopped before the subsequent migration-and-rollback cases; an earlier local run that passed those scenarios remains historical evidence only. The run-scoped Compose project, PostgreSQL volume, and uniquely tagged test images were cleaned. No publication was attempted.

Per the publication gate, no files were staged, no commit or push was made, no PR was created, and no teammate review was requested. The current branch remains at the integrated baseline with the reviewed changes uncommitted. Diagnose and correct the real Docker candidate scenario, rerun the complete required verification, and only then resume PR publication. Hosted CI, GHCR publication, and live deployment remain unverified. `actionlint` is unavailable; `git diff --check` passed.


## AH-CI-03 real Docker environment-precedence blocker corrected (2026-12-17)

The earlier PR-prepublication failure was reproduced before changing code under the Docker CI job's process-level image environment. Candidate C was built as `paylink-ci03/c-066a382a94a1`, image `sha256:c4d13f96baf1d775ca4cd6c4e41f246663c338c5e83e15408e3fdaa82d0b96aa`, with entrypoint `sh -c 'exit 23'`. Its intended config was genuinely broken. However, the deployment helper wrote the candidate image into a merged `--env-file` but did not pass the resolved environment dictionary to `docker compose`; the inherited `PAYLINK_API_IMAGE=paylink-api:diagnose-5c8e523454` had higher Compose interpolation precedence. Compose created a new healthy Java container (ID `b58e5f5198715a4afa69d497c64a5c065c87d10714a08e9c4f5817b932e6b77c`, image `sha256:4ab2796d7d8b4939d6987800aee7515ff2696387592a55a541f209fb9ff0733f`) and release state incorrectly marked C healthy. This was neither stale readiness nor reuse of B; the wrong process-level image value selected a different image. The `docker compose up --wait` exit status propagated correctly for the image Compose actually started.

The smallest fix is confined to `scripts/deploy/release.py` and `scripts/deploy/test_release.py`: `Compose.run` accepts an optional subprocess environment, and `Compose.apply` passes the resolved host-plus-release environment so candidate image, provider image and source labels override unrelated CI variables. The new regression asserts those values win when conflicting CI smoke image values exist. No retry, sleep, weakened assertion or changed expected return code was added. Compose health checks, PostgreSQL persistence, exact live Flyway verification, rollback/state recording, GHCR safeguards, disabled public deployment jobs, and required `Build and Test` remain intact.

Three consecutive independent real Docker deployment suites passed, followed by a fourth workflow-style smoke/deployment run under CI-level image variables:

- `fixrun-50162b2db5`: C returned 1; automatic rollback succeeded. Candidate `sha256:7e6e796a1221a165d19efb45300cd5de2b99aa87c6ab3db1f346905137b46ce7`; restored healthy B `sha256:efc5f3ed713cebf14146db2c8b1840847aed473a59998360b6f23621c14f2fe6`.
- `fixrun2-a32bb2b031`: candidate C was `unhealthy`, restarting with exit 23; return 1. Candidate `sha256:8a8e1059390b583dec40ebd2a0b85b1aee9e8e8620120c5985527bf65d4bde70`; restored healthy B `sha256:fbbc9d4d45caf23408fcbea51b396364558916b230658344414f42506a94cf73`.
- `fixrun3-a32bb2b031`: candidate C was `unhealthy`, restarting with exit 23; return 1. Candidate `sha256:a27e313d6edf1d8de76006a9fe30686e901517f56bc617baa848a8ad224558dd`; restored healthy B `sha256:8bf2330ff2d3501d1f7ee24b64182eebd56860fe63ce5ad60b4f0320656fb3a7`.

All runs passed initial A, healthy B replacement, synthetic PostgreSQL data preservation, failed C with exact B restoration, and a real synthetic V12 migration that blocked automatic and later manual rollback. Unit regressions also reject unknown, missing, failed, additional, wrong-script and checksum-mismatched Flyway history. The fourth workflow-style run passed Java 27 image startup, all 11 packaged migration checks against live PostgreSQL, Actuator/database/OpenAPI/provider smoke, and the complete deployment scenario. Test-owned Docker projects and temporary images were removed.

Final verification: `mvnw.cmd -B -ntp clean verify` passed with 332 Surefire tests (3 skipped), 201 PostgreSQL/Failsafe tests (none skipped), JaCoCo passing its strictly-above-70% domain gate (193 classes overall; 36 included domain classes), and Checkstyle 0 violations. Maven report guard plus regression tests passed. Python provider, CI helper, deployment and publication regressions passed (54 tests total); six actual provider mock tests passed. Clean `npm ci`, OpenAPI validation (152 assertions, 31 examples and all three validator regressions), and npm audit passed with 0 vulnerabilities; Redocly retained two existing document warnings. Workflow YAML and all 35 Bash run blocks passed structural/syntax validation. `actionlint` is not installed and is not claimed. `git diff --check` passed. Latest `origin/develop` and branch HEAD are both `99e4a2c5025ae175bc585729c48ec175790c5e1c`; there were no new baseline commits or conflicts. No files were staged; no commit, push, PR, merge, GHCR write, runner registration or live deployment occurred. Public deployment remains hard-disabled. The detailed evidence and complete focused patch are in `D:/Projects/PayLink-AH-CI-03-Deployment-Review.md`.

This blocker is locally resolved and stopped for final source review. Prior prepublication failure records above remain historical evidence and are superseded by this correction entry.

## AH-CI-03 final source verification after PR #47 integration (2026-12-17)

Fetched `origin/develop` at `20557d0b3c137a5f9d06571b009a1e479e23ce7d`, the PR #47 merge. Its payment-admission and persistence changes were inspected and fast-forward integrated before verification; no path conflicts occurred. A later fetch found no newer develop commits. The required `Build and Test` ruleset context remains unchanged; the active develop/main rulesets are unchanged, and both public deployment jobs still have `if: false`.

The deployment environment correction now passes the resolved host values to Compose operations and updates the Compose instance to the selected manifest for candidate and rollback health, diagnostics, and Flyway checks. The real Docker regression injects conflicting inherited CI image/source values, captures candidate C before rollback, and verifies its exact tag/image ID, exit-23 entrypoint, source/revision labels, startup/restart, failed readiness and failed attempt state. Each of three independent final rehearsals (`stable-c8cc2c7702-a/b/c`) passed initial A, healthy B, exact B image restoration after C, PostgreSQL marker preservation, dynamic V12 application, and automatic/manual rollback rejection after incompatible live Flyway history.

The source review also corrected a publication identity mismatch. Docker's local image ID is the top-level image manifest or index digest, not its embedded config digest. The publisher now compares local and registry top-level manifest digests and fails closed on inspection errors or any different digest. Publisher regressions passed, and a local-only registry experiment successfully pushed both actual BuildKit images, returned their exact local manifest digests, and verified idempotent repeat publication. This did not write to GHCR.

Final Maven `clean verify` passed: 340 Surefire and 224 PostgreSQL/Failsafe tests, all with zero failures/errors/skips; JaCoCo 0.8.16 analyzed 195 project classes and enforced `0.700001` line coverage on 38 line-bearing domain classes (605/625 lines, 96.8%), while the XML report contains 47 domain bytecode entries across 28 source files in five packages. Nine interface bytecode entries have no line counters; they are not removed by an exclusion. Checkstyle had zero violations and the Maven report guard passed. The older three-skip record corresponds to the three Docker-conditional methods in `PaylinkApplicationTests`; the prior per-test XML is not retained. In this final Docker-enabled run all three passed and current Surefire/Failsafe totals show zero skipped. No `@Disabled`, `@Ignore`, Maven skip flag or test exclusion was added.

All 56 Python CI, provider, deployment, publication, aggregate, report-guard, Flyway and smoke-helper regressions passed; the six actual ElectroCo provider tests passed. A clean `npm ci`, pinned Redocly/AJV validation (152 assertions, 31 examples, all three extensibility regressions), and `npm audit` passed with zero vulnerabilities. Two existing Redocly warnings remain (missing license and example.com server). Both workflow YAML files parsed, all 35 Bash blocks passed `bash -n`, and the aggregate requirements and deployment hard-disable guards passed structural checks. `actionlint` is unavailable. The real Docker smoke and three deployment rehearsals passed. `git diff --check` passed.

At this source-review checkpoint no changes were staged or committed and no push, PR, reviewer request, GHCR publication, runner registration, ruleset change or live deployment had occurred. Hosted checks and review were pending conditional publication. The current authoritative review report is `D:/Projects/PayLink-AH-CI-03-Deployment-Review.md`.

## Finalization PR 3/4 - Spring Security, authorization and REST APIs (2026-12-17)

Implemented in a separate worktree on `feature/security-rest-apis`, based on refreshed `origin/develop` at `20557d0b3c137a5f9d06571b009a1e479e23ce7d`. The primary worktree and other active worktrees were not modified. No schema migration was added.

Added a stateless Spring Security chain, opaque bearer validation through the existing Authentication service, persisted-role principal and trusted ActorContext access, deny-by-default routes, sanitized Problem Details, request correlation, and explicit CORS. Added Authentication login/logout, customer registration/current profile, Support/Admin account lookup, Support block history/create/lift, owner-scoped Wallet balance/history, and the Agent D47 cash top-up HTTP adapter. Updated OpenAPI, traceability, architecture/security/API docs, and deployment smoke wording. No privileged registration or temporary production stubs were added.

Existing D47 cash movement and ledger posting are reused. Card top-up remains dependent on PR #46; verification mutation and the D15 gate remain dependent on PR #43. At the last hosted-state check, #43 and #46 were open, review-required and blocked on approval, with all reported checks passing; #45 was merged. Payment-owned lookup #44 and lifecycle #49 were also open and review-required, so their HTTP APIs are not implemented here. No dependency PR was merged by this work.

Final local verification passed: `mvnw -B clean verify` ran 353 Surefire tests and 229 Failsafe PostgreSQL integration tests, with zero failures/errors/skips; JaCoCo aggregate line coverage was 2,731/2,964 (92.14%) and the configured domain coverage check passed; Checkstyle had zero violations. The first full run exposed an invalid phone number in the new HTTP registration fixture; its generator was corrected and the final clean run passed. Focused `SecurityRestApiIT` rerun also passed all 3 cases.

OpenAPI validation passed 408 contract assertions and 76 request/response examples. Redocly reported two baseline warnings: missing `info.license` and the existing localhost development server. Provider runner regressions passed (6), ElectroCo mock tests passed (6), Docker smoke regressions passed (4), Flyway guard regressions passed (7), and Maven report-guard regressions passed (9). Isolated Docker Compose config, API and ElectroCo image builds, PostgreSQL/API/provider startup, health/OpenAPI smoke, and application-JAR migration verification passed with all 11 packaged migrations applied. `git diff --check` passed.

`SecurityRestApiIT` exercises assembled-app HTTP flows for registration, login/logout, account profile, Wallet balance and movement history, Agent cash top-up and replay, Support block operations, and Admin account lookup against PostgreSQL. Deployment smoke covers health and generated OpenAPI only. No card-funding HTTP flow or full Payment end-to-end flow is claimed. No migrations were changed; the currently available base is V1-V11, while #43 and #46 retain their V12-V14 work on separate unmerged branches.

## Phase 2 integration session · 18 December 2026

The six entries below summarize separate tasks in the supplied release, strict performance and follow-up instructions. They record Codex corrections during execution. They do not represent six separate student conversations or a teammate review.

| Date | Author | Stage | Tool and model | Prompt | Summary of answer | Verdict and why |
|---|---|---|---|---|---|---|
| 2026-12-18 | Integration session | V2 | OpenAI Codex | Review and incorporate the two unique commits from #55. Keep V2 mock-only. | Two competing implementations and an unsigned status operation remained when combined. | Fixed by selecting one adapter and signing GET with method and path. POST signs exact bytes. No provider approval inferred. |
| 2026-12-18 | Integration session | Throughput | OpenAI Codex | Verify completed payments independently of earlier E17 results. | Earlier results classified acceptance by the client start and eventual response. | Rejected for completion accounting. Count PostgreSQL commit timestamps and publish client and completion distributions separately. |
| 2026-12-18 | Integration session | Load instrumentation | OpenAI Codex | Profile bottlenecks without losing outcomes. | A host timeout interrupted a container sampler and coincided with PostgreSQL recovery during drain. | Fixed by giving each sampler a finite loop. Retain the interrupted scan as diagnostic evidence only. |
| 2026-12-18 | Integration session | Financial concurrency | OpenAI Codex | Find the smallest safe improvement while preserving wallet safety. | First implementation serialized every posting on a shared system account. | Fixed by reserving that lock for the missing-bucket creation path. A competing transaction now holds the shared lock in a regression test. |
| 2026-12-18 | Integration session | Event delivery | OpenAI Codex | Evolve Notifications and Reconciliation with RabbitMQ and a transactional outbox. | Initial test enabled the broker but inherited disabled notification dispatch from the build. | Fixed the test configuration so a consumed message must also lead to two actual delivery attempts. |
| 2026-12-18 | Integration session | Upgrade path | OpenAI Codex | Fix confirmed failures and verify again. | The migration inventory included V19 while two upgrade assertions still expected V18. | Fixed by deriving the number of unapplied versions from the inventory. Existing-data assertions stay in place. |
