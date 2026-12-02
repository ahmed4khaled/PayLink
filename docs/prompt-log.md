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
