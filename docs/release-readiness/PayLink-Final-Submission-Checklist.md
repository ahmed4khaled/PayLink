# PayLink Final Submission Checklist

Primary authority: the original 16-page Student Brief, SHA-256 `72ed204ca90087cd5aa88bd239de4314bf32f244bda47adf503f13228efcdbc`. The [requirements matrix](PayLink-Final-Requirements-Matrix.md) maps every FR, all eight Hard Cases, six NFRs, and academic evidence.

## Repository and requirements pack

- [x] Source, traceability, at least 25 GWT user stories, prioritized requirements, ambiguity decisions, and six measurable NFRs are present under `docs/`.
- [x] Use case, domain class, payment sequence, failed-payment release sequence, state, ERD, and evolved outbox/broker diagram sources are present.
- [x] All eight PlantUML sources render successfully; the evolved broker architecture was visually inspected.
- [x] Architecture evolution, patterns/SOLID, current AI critiques, refactoring history, eight-minute demo plan, and separate guides for Ahmed, Basmala, and Sama are documented.
- [ ] Team confirms instructor/TA access to the course repository and private-repository policy.
- [ ] Team confirms formal Phase 1/Phase 2 leadership rotation; technical commit history is not treated as formal role assignment.

## System and release validation

- [x] Final `mvnw.cmd -B clean verify`: 462 Surefire passes; 316 Failsafe tests, 0 failures/errors, and 1 intentionally environment-gated fixture skip; Checkstyle 0 violations.
- [x] JaCoCo domain gate: 96.17% line and 82.68% branch coverage; whole-production lines 92.03%.
- [x] Provider runner/tests, 408-assertion OpenAPI validation, isolated Docker demo, financial invariants, and Flyway V1-V19 fresh/upgrade checks passed.
- [x] Opt-in Postman fixture passed separately; executable Newman collection passed 5 requests and 11 assertions. Test fixture uses audited application wallet funding.
- [x] Final PDF is generated from the committed tree, checked at 3 pages (limit 15), and includes the required report topics; final ZIP includes the PDF and exact source SHA.
- [x] Reproduction commands: `python scripts/submission/build_report.py docs/phase2/final-report.md target/submission/PayLink-Final-Report.pdf`, followed on a clean commit by `python scripts/submission/package_submission.py target/submission/PayLink-Submission.zip`.
- [x] Changes are pushed to the existing PR #56 branch; hosted checks are checked against the exact pushed SHA.
- [x] PR #51 was independently inspected and its exact head/checks recorded. It remains separate.
- [ ] Obtain teammate review and protected-branch approvals before any merge. No merge or close is authorized by this checklist.

## Academic deliverables

- [x] Five patterns, SOLID mapping, ADRs, architecture evolution and genuine current-code AI critiques have concrete evidence.
- [ ] Resolve the historical per-pattern `code before` and student-authored critique gap using authentic team records or instructor-approved alternative. Current audit critiques are labeled as new evidence and do not substitute for student work.
- [x] Eight-minute video run sheet and individual discussion guides for Ahmed, Basmala, and Sama exist.
- [x] Prompt log contains Phase 2 entries and records corrected/rejected suggestions; audit prompts are not attributed to students.
- [ ] Record the actual eight-minute video: real mock payment, a failed payment released only after evidence, and hosted pipeline. Show deployment only after an approved main deployment.
- [ ] Each teammate prepares to explain their own work and complete the brief's live 20-minute change and 10-minute discussion.
- [ ] Upload the approved PDF/video through the course process. Create the final tag only after explicit team/user approval.

## Scope and limitations

- Reconciliation remains report-only pending E13/E14 authority, file-completeness and revision-identity decisions.
- ElectroCo V2 remains mock-only until provider/instructor approval; V1 remains default.
- Optional FR-27 refund-after-completion and FR-28 daily totals are deferred.
- NFR-02 is not repeatably compliant: only two of three clean one-minute repeats met 100 payments/s; the five-minute run averaged 99.19/s.
- Two benchmark provider outcomes remain `UNKNOWN` and held. No outcome is fabricated and no hold is released without authoritative evidence.
