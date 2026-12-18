# PayLink Final Requirements Matrix

**Source:** official Student Brief, SHA-256 `72ed204ca90087cd5aa88bd239de4314bf32f244bda47adf503f13228efcdbc`. Repository `docs/requirements.pdf` is secondary and was not used as the source of truth. “Implemented” means present in the candidate and supported by local verification; it does not mean merged or instructor-approved.

## Functional requirements

| ID / priority | Requirement summary | Candidate status | Evidence / remaining condition |
|---|---|---|---|
| FR-1 Must | Customer registers at BASIC level | Implemented | Account registration REST and PostgreSQL tests; E17 registered 1,202 BASIC accounts through HTTP. |
| FR-2 Should | Upgrade to VERIFIED and raise limits | Implemented; authority confirmation open | Admin-only audited verification/evidence path and limit admission tests. AQ-02 still needs instructor/team confirmation of who may verify and acceptable evidence. |
| FR-3 Must | Available/held balance and history | Implemented | Ledger-derived wallet reads, owner-scoped history and PostgreSQL pagination/security coverage. |
| FR-4 Must | Simulated card or agent-cash top-up | Implemented | Card-provider and agent cash paths with idempotent balanced ledger postings and audit. |
| FR-5 Must | Ledger entry on every balance change; derive balances | Implemented | Append-only balanced posting constraints; wallet persistence/concurrency tests; E17 balance and ledger invariants. |
| FR-6 Must | Admin adds, edits and disables billers/services | Implemented | Catalog management service/API, optimistic versions, audit transactions and stale-write tests. |
| FR-7 Must | Customer sees billers and required input fields | Implemented | Catalog discovery and authenticated REST contract; OpenAPI and API journey coverage. |
| FR-8 Must | Inquiry displays amount, fee and total before payment | Implemented | Three provider inquiry routes, fee quote and authenticated payment journey tests. |
| FR-9 Must | Pay bill from wallet | Implemented | Payment lifecycle, provider dispatch, holds, capture/release and real HTTP journeys. |
| FR-10 Must | Same idempotency key returns original result | Implemented | Payer-scoped key/quote validation and concurrent PostgreSQL replay coverage. |
| FR-11 Must | Only official payment transitions | Implemented | Payment state guard and transition/regression suites, including timeout and provider outcomes. |
| FR-12 Must | Hold before provider call; release on failure | Implemented | Payment/Wallet transactional lifecycle and AquaCo refusal/release tests. |
| FR-13 Must | Timeout becomes Unknown and uses retry schedule | Implemented with policy limits | Payment recovery worker, retry schedule and unknown-state tests. Verify provider-specific operational schedule before production use. |
| FR-14 Must | TopUpNet asynchronous callbacks; ignore duplicates | Implemented for mock | Mock-profile HMAC callback authentication, binding, receipt/outcome transaction, durable deduplication and duplicate/conflict tests. Production provider callback contract remains unapproved. |
| FR-15 Must | ElectroCo, AquaCo and TopUpNet integrations | Implemented V1/mock and provisional V2 | All three V1 adapters and mocks pass. PR #55's two unique V2 commits are in PR #56 with mock-profile selection, signed POST/GET and contract tests. External provider approval remains open. |
| FR-16 Must | Fixed, tiered and promotional fee rules | Implemented; business interpretation tracked | Fee/commission rules, versioned changes and tests exist. Preserve exact official values and resolve E19 any unclear fee/inquiry boundary before treating policy as externally approved. |
| FR-17 Should | Agent pays for customer and earns commission | Implemented | Agent payment path and once-only commission posting; ledger and actor audit tests. |
| FR-18 Must | Reject single/daily limit breach with reason | Implemented | V18 exact-decimal daily/single limits, admission checks, Admin runtime edit and REST rejection tests. |
| FR-19 Should | More than five payments per 60 seconds blocks 10 minutes | Implemented | Fraud velocity policy, persistence and admission regressions. E17 kept each customer at five attempts maximum. |
| FR-20 Must | Support searches reference and sees history | Implemented | Support-only lookup/history routes and authorization tests. |
| FR-21 Should | Support blocks/unblocks account | Implemented | Audited Support REST block/lift operations and PostgreSQL/security coverage. |
| FR-22 Must | SMS and push on completion/failure | Implemented as durable intents and local delivery path | Payment outcomes persist both intents atomically; channel transport is asynchronous. External SMS/push credentials are not represented as production integrations. |
| FR-23 Should | Retry failed notifications three times then mark undelivered | Implemented | Notification attempt/retry state and persistence regressions; final outage behavior remains part of the HC-05 test evidence. |
| FR-24 Should | Admin changes fee/limit values without redeploy | Implemented | Versioned fee configuration and [V18 runtime limits](../phase2/runtime-payment-limits.md); Admin update is audited and stale versions return 409. |
| FR-25 Must | Audit every money movement and Admin action | Implemented; measured for payment movements | Audit writes share financial/configuration transactions. E17 audited repeat found 0 missing audit links over 12,020 payment movements. |
| FR-26 Should | Daily reconciliation report from settlement file | Partial / blocked by authority decisions | Import, immutable evidence and deterministic report findings exist. No production daily file selector/use case; E13/E14 block authoritative scope and automated outcomes. |
| FR-27 Could | Support approves refund of completed payment | Not implemented | Optional requirement; scope, approval policy and compensating ledger rules are not authorized here. |
| FR-28 Could | Admin daily payment/fee/commission/failure totals | Not implemented | Optional requirement; no verified Admin aggregate report route identified. |

## Hard cases (§2.7)

| HC | Required outcome | Status | Evidence / gap |
|---|---|---|---|
| HC-01 | Duplicate client request gives one charge and original result | Pass | Concurrent idempotency replay and database invariant tests; no duplicate financial effects in E17. |
| HC-02 | ElectroCo 12-second response becomes Unknown; funds remain held | Pass | Delayed mock/payment lifecycle integration coverage; timeout is below the mock delay and recovery retains held funds. |
| HC-03 | AquaCo refusal fails payment, releases hold and sends clear SMS | Pass, regression strengthened | `PaymentRestJourneyIT.waterRejectionReleasesHoldAndUncertainSubmissionsRecoverFromProviderStatus` verifies FAILED then REFUNDED history, exactly one release, zero held funds, stable customer-safe reason, and the explanatory SMS. |
| HC-04 | Competing spend admits only affordable payment; no negative balance | Pass | Database concurrency test and E17 negative-wallet check (0). |
| HC-05 | SMS outage does not reverse completed payment; retry then undelivered | Pass, end-to-end PostgreSQL regression | `PaymentRestJourneyIT.completedPaymentStaysCompletedWhenSmsRetriesExhaust` completes and captures the payment, exhausts the initial SMS attempt plus three retries, then verifies terminal delivery failure and unchanged payment/ledger state. |
| HC-06 | Duplicate TopUpNet success callback completes once and is logged | Pass for mock callback | Authenticated callback binding, receipt dedupe and outcome lock/concurrency tests. |
| HC-07 | Settlement marks FAILED payment; report flags discrepancy | Pass | F-001 fix and matcher/persistence regression; no Payment or Wallet state mutation. |
| HC-08 | Add a biller with only Integration/config changes | Pass for the V2 mock extension | PR #55's two unique commits are incorporated in PR #56. The production change boundary is limited to Integration plus mock/config/tests; V1 remains default and V2 is mock-profile only. See [boundary inventory](../phase2/electroco-v2-boundary.md). |

## Non-functional requirements (§3.3)

| NFR | Official target | Evidence and status |
|---|---|---|
| NFR-01 Correctness | Zero double charges and negative balances | Passed local concurrency/idempotency coverage and 55,500 payments across three clean strict repeats; zero duplicate effects and negative available balances. Two UNKNOWN payments remain held after provider-side status 404, with no speculative capture/release. |
| NFR-02 Performance | 100 payments/s sustained for 1 minute against mocks | **FAIL: not repeatable in all three clean runs.** Database commit-time windows recorded 6,019, 6,029 and 5,999 (100.317, 100.483, 99.983/s); mean 100.261/s, 2/3 at target. Five-minute cumulative-history run averaged 99.19/s. Strict report includes latency, drain, DB/JFR/resource evidence and financial checks. |
| NFR-03 Resilience | One biller outage does not stop other billers | Provider-specific unavailable scenarios and isolated adapter tests; Compose exposes independent mocks. Evidence is local mock behavior, not a production availability SLO. |
| NFR-04 Modifiability | Adding a biller touches Integration and configuration only | Mock V2 extension has the reviewed Integration/config/mock/tests boundary. V1 remains default; external provider deployment approval is separate. |
| NFR-05 Auditability | 100% of money movements have actor/time/reason audit | E17 audited repeat: 12,020/12,020 payment HOLD/CAPTURE movements had an `audit_log_entries.movement_id` link; 0 missing. This is payment-load evidence, not a proof over every possible Admin/funding path. |
| NFR-06 Testability | At least 70% domain line coverage measured in CI | Final JaCoCo domain-line gate passed: 1,055/1,097 domain lines (96.17%). Whole production line report: 5,279/5,736 (92.03%). Coverage scope/gate is documented in CI; do not equate the whole-production ratio with the domain-only denominator. |

## Technical and academic deliverables

| Brief item | Status | Remaining work |
|---|---|---|
| Java/Spring Boot; relational DB; 10+ tables; repository migrations | Implemented | Fresh PostgreSQL V1–V19 and tested upgrade paths pass in the final Maven run. |
| At least 20 REST operations and OpenAPI | Implemented | 31 paths / 33 operations; OpenAPI validation passed with two metadata/server-url warnings. |
| Async flow; Dockerfile and Compose stack | Implemented and evolved | V19 durable outbox, RabbitMQ overlay, notification workers and reconciliation report requests; base stack keeps existing operation. |
| Five design patterns with before/prompt/critique/final code evidence | Five patterns and genuine current AI code critiques are documented; academic evidence is partial | See [pattern/refactoring report](PayLink-Design-Patterns-and-Refactoring-Report.md) and [AI review evidence](../phase2/ai-code-review-evidence.md). Historical pre-pattern executable code is unavailable for patterns introduced directly with their modules, and the brief asks for student critique. The new audit review is accurately labeled and does not claim student authorship or recreate past conversations. |
| Three ADRs and quality attribute analysis | ADR-001?003 plus ADR-006 | See docs/phase2/quality-deployment.md for performance, availability, modifiability and local/VM/managed-container comparison. |
| Evolved Notifications and Reconciliation via broker/event bus/service split | Implemented and tested locally | V19 outbox, RabbitMQ Compose overlay, Notification workers and explicit report-only Reconciliation consumer. RabbitWorkIT verifies rollback, outage/recovery and duplicates. Daily production scope remains unresolved. |
| ElectroCo V2 integration-only change | Implemented for mock/test | Reviewed PR #55 commits incorporated. See exact file boundary in docs/phase2/electroco-v2-boundary.md. Production provider approval is pending. |
| CI, image publication and local deploy/health/rollback | CI present; deployment PR separate | PR #51 is independently green and needs review/merge approval. The candidate does not yet include its publication/deployment fix. |
| Final report, demo, submission PDF and final tag | Expanded report and bounded PDF/ZIP prepared after final commit; runnable demo verified | The final completion report contains the measured local verification. Actual video and approved main deployment are not recorded. Formal teammate review, role rotation confirmation, course upload, and final tag remain human gates. |

## Authority and scope notes

- The Student Brief is the sole authoritative source for requirement wording and numeric values.
- E13 (what settlement evidence is definitive and what absence proves) and E14 (provider file identity/revision semantics) remain open. The safe current behavior is immutable evidence and report-only findings.
- User-approved provisional ElectroCo mock behavior in PR #55 is not provider, instructor or team approval. Consolidated V2 signs GET status method/path; POST signatures remain body-only. Freshness, replay, key lifecycle and the external contract remain unapproved.
- Requirement status describes the integrated candidate's local behavior. A PR check, local test, or implementation decision does not substitute for required teammate review or instructor approval.
