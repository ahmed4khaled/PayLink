# PayLink Repository Hygiene Report

**Scope:** isolated PR #56 publication worktree. No other team worktree, branch, checkout, or recovery record was altered.

## Before and after

| Measure | Preserved checkpoint / before cleanup | After bounded cleanup |
|---|---:|---:|
| Tracked files | 556 | 565 (the 9 required completion deliverables are now tracked) |
| Tracked file contents | 11,541,013 bytes (11.01 MiB) | approximately 11.12 MiB |
| Ignored/generated files | 8,922 files / 187,485,928 bytes | 0 before final PDF/ZIP generation |
| Repository worktree contents | 9,478 files / 189.83 MiB | 565 files / approximately 11.12 MiB before the separately generated submission outputs |
| PR #56 complete diff from `develop` | 383 files at preserved checkpoint | 395 files after 9 required additions and 3 source/test/ADR updates |

Tracked content size sums file contents, not Git metadata. Worktree size excludes the shared Git object store and sibling worktrees. The final PDF and ZIP are intentionally generated under ignored `target/submission`; they do not change tracked file counts or tracked source size. Their paths and ZIP source commit are recorded in the final handover and package manifest.

## Disposition

| Classification | Disposition and examples |
|---|---|
| KEEP | All 395 files in the final PR diff: application/tests, all migrations, Docker/RabbitMQ/CI/deployment and rollback configuration, OpenAPI/Swagger, Postman collection and opt-in fixture, required PlantUML sources, ADRs, requirement pack, prompt log and TDD/team history, the final academic reports, and historical reproducible benchmark exports/scripts. `docs/requirements.pdf` is retained as the required requirements-pack deliverable; no copy of the original Student Brief is tracked. |
| CONSOLIDATE | Postman owns one idempotency-key default and creates a run key during inquiry; the duplicate environment default was removed. AquaCo's confirmed over-bill outcome uses one safe PayLink-owned result code and one customer explanation. |
| ARCHIVE LOCALLY | Credential-free final verification summary and rendered PlantUML previews are outside the tracked worktree. Existing benchmark exports remain tracked because the performance report cites their raw measurements and profiles. |
| REMOVE | No tracked file passed the quick reference and deliverable check for safe deletion. Removed ignored Postman credentials, local Compose secrets, Newman and npm dependency caches, Python bytecode, Maven jars/classes/test outputs/reports, temporary PDF/PlantUML tools and generated checkstyle files. Local generated test logs are not included in the source or submission ZIP. |
| IGNORE | Final PDF/ZIP are generated locally in ignored `target/submission`. The source tree has no ignored files before those final outputs are generated. |
| REVIEW REQUIRED | Independent PR reviews and protected approvals, course repository policy, formal role rotation, video and individual discussion, external provider approval, instructor decisions E13/E14/E19, main deployment, course upload, and final tag. |

## Audit results

- Full `origin/develop...integration/unified` candidate diff was inventoried by extension and directory: 208 Java files, 9 SQL migrations, 51 Markdown files, test/configuration/tooling, and retained benchmark evidence. The final pass adds nine required report/diagram sources and updates three previously unchanged source/test/ADR files.
- The final code diff was inspected. The only product fix in this pass is AquaCo's stable safe failure explanation; the database journey verifies failure/refund history, one release, no held balance, and delivered SMS. The SMS-outage regression verifies captured payment state is not reversed.
- Required baseline documents and benchmark files were referenced before disposition. No raw implementation transcript, generated cache, experiment, backup, or machine-specific configuration is tracked. The mandatory prompt log and its referenced prompt source are retained.
- Markdown audit: 165 tracked local links checked, 0 broken. PlantUML validation: all 8 diagram sources rendered successfully. High-confidence credential signature scan: 0 matches; no private local environment files remain in the worktree. Machine-specific absolute paths were removed from shareable docs.
- Dependency scan results were reviewed against runtime and test use. Spring starters/drivers remain because they provide runtime or test infrastructure. Bouncy Castle remains because Spring Security Argon2 loads it reflectively. The unused test-only `spring-security-test` dependency was removed; the final full Maven build passed.
- OpenAPI npm audit returned 0 vulnerabilities. The validator's two existing metadata/server URL warnings remain documented. Newman was a temporary validation tool and was not added as a project dependency.

No force-push, history rewrite, PR merge/close, worktree removal, or recovery-data deletion was performed.
