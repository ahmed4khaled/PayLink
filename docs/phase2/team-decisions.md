# Phase 2 team decision register

Recommendations are for discussion. The decision owner brings a proposal to review and records the agreed outcome, reviewer, date, and source. Follow the requirements register's TA route for open brief interpretations. Preserve AQ-08 and AQ-13 as resolved and the recorded user approvals within their stated scope.

| Decision | Status and recommended next choice | Affected modules | Decision owner | Instructor/TA |
|---|---|---|---|---|
| AQ-01 Registration fields | Open. Agree on minimal identifier and contact data for the demo. | Accounts, Auth, Notifications | Accounts/Auth lead | Yes |
| AQ-02 Verification upgrade | Open. Use an audited staff approval with mock evidence and agree on the reviewer role. | Accounts, Fraud, Audit | Accounts/Auth lead | Yes |
| AQ-03 Simulated card | Open. Model deterministic approve, decline and timeout outcomes and a stable merchant reference. Agree on limits. | Wallet, Integration | Wallet lead | Yes |
| AQ-04 Provisioning and credential lookup | Internal auth selected. Login key and issuance/reset remain deferred. Agree on demo provisioning for all roles before choosing the key. | Accounts, Auth, Support | Accounts/Auth lead | Yes |
| AQ-05 Inquiry failure/timeout | Error behavior partly decided. Prefer one bounded inquiry and explicit client retry. | Payment, Integration | Integration lead | Yes for timeout semantics |
| AQ-06 Quote changes | Open. Prefer an expiring quote and reconfirmation for changed amount or fee. | Payments, Fees, Catalog | Payment lead | Yes |
| AQ-07 Completed refund | Deferred. Keep optional. Decide eligibility, amount, funding and reversal together if activated. | Payments, Wallet, Support | Payment lead | Yes if activated |
| AQ-09 Callback verification | Open. Consider the mock contract with signed requests and stable event IDs. | Integration, Payments, Auth | Integration lead | Yes for graded mock contract |
| AQ-10 Blocking in-flight work | Open for manual blocking. Recommend blocking new admissions while allowing already admitted work to resolve. Preserve the user-approved velocity interpretation. | Accounts, Fraud, Payment | Accounts and Payment leads | Yes |
| AQ-11 Business timezone | Open. Recommend recording instants in UTC and using a configured `Africa/Cairo` business day if agreed. | Payments, Fraud, Fees, Reconciliation | Payment lead | Yes |
| AQ-12 Optional refund approval | User approved a proposal for one authorized Support reviewer and full audit. Team/TA confirmation pending, only relevant if FR-27 is activated. | Support, Audit, Wallet | Support lead | Yes if activated |
| AQ-14 Daily exposure and velocity boundary | Daily policy open. Recommend counting admitted holds plus completed spend using full totals, free capacity after definitive release, and exclude rejected amounts. The approved velocity count includes distinct attempts later rejected. Confirm window boundaries and replay treatment. | Fraud, Payments, Wallet | Payment lead | Yes for unresolved semantics |
| AQ-15 Inquiry offsets | User-approved offsets +1/+5/+15 from first `Unknown` entry. Retain the recorded interpretation. | Payment, Integration | Payment lead | Acknowledge if required |
| AQ-16 Push retries | Open. Confirm whether push adopts SMS/email retry count. Align the US-024 summary with detailed criteria after approval. | Notifications | Notifications lead | Yes |
| Agent-assisted funding and authority | Open. Confirm whose wallet funds the payment and how the agent is authorized to act for a customer. | Auth, Accounts, Wallet, Payments | Accounts and Payment leads | Yes |
| Auth policy and grading scope | Proposed. Agree on session expiry, inactivity, lockout, password reset, concurrent sessions, contact data, and endpoint permissions. | Auth, Support, API | Accounts/Auth lead | Yes for scope and acceptance |
| Money precision and fee boundaries | Proposed. Agree on EGP scale and rounding at pricing boundaries, single-limit basis, zero-fee commission, and promotion date overlap. | Wallet, Fees, Fraud | Wallet and Fees leads | Yes for business semantics |
| Pending and settlement evidence | Proposed. Define treatment of an accepted TopUpNet request with a lost callback, sufficient evidence for resolution, and import conflict handling. Leave uncertain funds held. | Integration, Payments, Reconciliation | Payment lead | Yes for lifecycle interpretation |
| Data ownership, ledger and migrations | Proposed in ADR-003. Confirm wallet lock protocol, SQL types, counterparty model, and migration coordination. | All DB owners | Wallet/database lead | Team review, TA if it changes requirements |
| Module boundaries and HTTP contracts | Proposed in ADR-001 and module contracts. Approve exported API packages and error mapping before publishing schemas. | All modules | All three developers | Team review |
| Async evolution | Proposed in ADR-002. Preserve separate local and broker-backed milestones. Select transport, safe payloads and retry/receipt behavior later. | Payments, Notifications, Reconciliation | Async lead | Confirm grading expectations |
| NFR-07–09 and performance measurement | Team proposals require validation. Agree on security, availability, usability and how the existing payment throughput target is measured. | API, Operations, Tests | Team | Yes |
| Release and scope | Preserve ElectroCo V1 before V2. Keep NetCo and completed refunds optional. Confirm deployment comparison and final CI/ruleset expectations. | Integration, DevOps | Release lead | Yes for grading scope |

## Phase 1 discrepancies to review

- The architecture describes internal authentication in the present tense. It is a design decision and the foundation has no authentication workflow.
- The class diagram places velocity after rules that can short-circuit. Under the approved attempt-count interpretation, record distinct attempts before those checks can reject them.
- The ERD gives all postings a wallet. The payment sequence also allocates biller principal and fee income. ADR-003 proposes explicit ledger accounts for these postings.
- The US-024 summary mentions push retries, while the detailed criteria leave them open under AQ-16.
- Traceability describes older prompt-log and requirements PDF status. Recheck those statements when reviewing the Phase 1 documents. The official Student Brief is referenced but is absent from the tracked repository.

The foundation leaves the [Phase 1 requirements](../requirements.md), [diagrams](../design/), and submission tag intact.
