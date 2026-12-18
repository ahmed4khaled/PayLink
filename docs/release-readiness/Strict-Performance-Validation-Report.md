# PayLink strict performance validation

**Date** 18 December 2026. **Branch** `integration/unified` in isolated checkout `D:\Projects\PayLink\.worktrees\pr56-publish-audit`. The final published SHA and hosted CI result are recorded in the release addendum after publication.

## A. Authoritative requirements

The Student Brief is `D:\Download\PayLink Year Work Project - Student Brief.pdf`, SHA-256 `72ed204ca90087cd5aa88bd239de4314bf32f244bda47adf503f13228efcdbc`. Its page 10, §3.3 performance row states exactly “100 payments per second sustained for 1 minute against the mock billers.” It has no printed numerical ID. Repository `docs/requirements.md` calls it **NFR-02**. The brief does not define the counting boundary for asynchronous payments. The team asked for instructor clarification in `docs/phase2/instructor-clarifications.md`; no answer is on record. We conservatively show offered, HTTP accepted and PostgreSQL committed completion separately. Page 10 also requires, verbatim, “Zero double charges and zero negative balances in the concurrency and duplicate tests” and “100% of money movements have an audit record with who, when and why.” The page 10 resilience row says “A biller outage does not stop payments to other billers.”

The brief specifies no p95 or p99 response target, no 300 ms ceiling, no concurrent-user count, no numerical error budget and no scalability ratio. Those candidate criteria are **NOT APPLICABLE** as mandatory thresholds. Page 3 §2.4 says ElectroCo is fast under one second, AquaCo is slower at two to four seconds, and TopUpNet accepts first and calls back minutes later. These are provider behaviors retained by the mocks. Page 5 §2.6 caps velocity at five attempts in 60 seconds, with a ten-minute block after the threshold, and caps BASIC daily payment exposure at 5,000 EGP. No fraud or financial protection was turned off for the benchmark.

## B. Previous E17 benchmark

The old [E17 report](PayLink-Performance-Report.md) described three 60-second HTTP runs of 6,000 offers at 100/s, 1,202 customers, and 2,000 per biller. Reported p95 was about 2,063 ms in the first run. The traced repeats each began 5,999 requests before the boundary. All payments completed eventually. The old driver classified offers by request start and checked final database outcomes after a drain. It did not prove 100 completed payments per second *within* the minute. Its TopUpNet delay override of zero seconds also differs from the mock's normal two-minute callback. Those results remain historical, with the limitation visible.

## C. Environment and controlled workload

The measured baseline is PR #56's verified `ade816878f747f3cd88b2456b5c7435e10d2e6d7` checkout. The first modification is `0b25d03bc7dbdc1480e41eff5051080c2583c805`, after its failing regression `213fbf4`. The evolved version adds `8a9bcbc` for mock connection queues and `6f5d8b2` for RabbitMQ/outbox. Configuration and final SHA are in the published branch history. A separate Compose project on loopback ports 27432 and 27880 was created for each fresh database. Other developer containers and data were left alone. PostgreSQL 17.12 has `fsync=on`, `synchronous_commit=on`, commit timestamps, lock logging and `pg_stat_statements`. Java 27, G1, 10 Hikari connections, a 12-vCPU/15.54-GiB Docker engine, and host i7-10850H with 12 logical CPUs and 32-GiB RAM were recorded. The first three runs used a 3.89-GiB maximum JVM heap. The database was 95.91 MB at baseline run start and 257.19 MB at narrowed run start. JFR, one-second container CPU/memory and 350-ms database samples were captured. The baseline used a single notification poll every two seconds and payment recovery batches of 50 every two seconds. The evolved overlay uses a private RabbitMQ 4 container, durable event IDs and three notification workers.

The fixture registered and authenticated 2,048 BASIC customers through real HTTP, seeded balanced and audited 4,800 EGP to each wallet, and acquired valid provider quotes through the real adapters. Each 100-EGP bill plus fee was 102.50 EGP for ElectroCo/AquaCo and 101.50 EGP for TopUpNet. Customers rotate to remain under fraud velocity and daily exposure limits. Quote setup used a 30-minute TTL to finish population before the run and counted every transient 503 retry separately. The open-loop client makes one POST per scheduled offer. Normal runs use the mock's 120-second callback delay. Warm-up, steady-state windows and drain are separated. Client sends, responses and PostgreSQL `pg_xact_commit_timestamp` on `payment_status_history` are different clocks. Half-open windows use the recorded clock calibration. The independent rate recomputation and boundary test are in `strict_export.py` and `test_strict_export.py`. Raw token-free observations, metadata, SQL top calls, plan excerpts, JFR summaries and resource samples are under [performance evidence](performance/). Requests with synthetic identifiers and private full JFR recordings are retained only outside the committed evidence directory.

## D. Baseline and first safe change

| Run and same 60-second target | Offers started | All HTTP accepts in window | Holds committed in window | All completions committed in window | Same-cohort completions | Final unresolved | HTTP p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| Original `baseline` | 6,000 | 5,996 | 6,000 | **4,927 (82.117/s)** | 3,929 | 0 | 3,219.684 ms |
| Lock-narrowed `narrowed` | 6,000 | 6,001, including prior-cohort responses | 6,000 | **6,001 (100.017/s)** | 3,930 | 1 UNKNOWN with hold | 2,120.154 ms |

All 6,000 baseline and narrowed payment POSTs eventually returned HTTP 201, although some finished after the target window. The before scan used different phase lengths and was diagnostic only. Its single unresolved payment and an interrupted PostgreSQL sampler are retained in [before evidence](performance/before/). The narrowed result establishes capacity for one minute but is **not a clean final pass** because one ordinary ElectroCo payment stayed UNKNOWN with its hold intact.

In the baseline minute, `pg_stat_statements` recorded 27,116 shared fee-account `FOR NO KEY UPDATE` reads at 343,645.55 ms total execution time. PostgreSQL logged 6,125 lock acquisitions above 10 ms. The narrowed minute logged 114, with sampled lock waiters falling from mean 3.946 to 0.024. JFR Hikari-associated parks fell from 13,665 to 2,303 during the target minute. The change reads the immutable fee-account identity without the shared write lock and keeps the account creation lock and double-check. The regression holds the fee row lock in a separate transaction and proves an unrelated existing-biller capture finishes under a one-second lock timeout. This does not weaken customer wallet or movement locking. A mock-side check also found 122 ElectroCo and eight AquaCo TCP listen drops across the first three runs; `8a9bcbc` raises all three mocks' pending connection queues to 256 without shortening delays.

Baseline p95 completion was dominated by the 120-second TopUpNet path. HTTP p95 is an observation, with no official 300-ms target. Approximate SQL calls per offered payment were 75.27 at the narrowed target, inclusive of background work; PostgreSQL connections were usually at the 10-connection Hikari ceiling. The original single notification poll did not keep up, with 28,856 target-cohort notification intents waiting at the narrowed cutoff. This is a delivery backlog, not lost financial outcomes.

## E. Individual mock billers

In the before scan each biller received 320 offers at 40/s for eight seconds. ElectroCo V1 completed 319 in that phase, with HTTP p95 50.916 ms and eventual end-to-end p95 47.274 ms. AquaCo completed 239 in its phase, with HTTP p95 2,123.818 ms, eventual end-to-end p95 2,115.207 ms and provider p50 2,004.302 ms. TopUpNet completed zero during its eight-second phase by design. Its HTTP p95 was 31.214 ms and eventual end-to-end p95 120,170.628 ms. All three measurements included their normal provider behavior. An isolated AquaCo refusal, duplicate callback, timeouts, lost callback recovery, concurrent wallet spend and completed failure release are exercised by the PostgreSQL/mock suites, outside the normal rate windows.

## E. Progressive scan

The 32-connection stack ran short 12-second steps through the same mixed provider rotation. The sequence is diagnostic because each window is short and TopUpNet completes asynchronously.

| Offered rate | Offers scheduled | HTTP responses before phase end | Database completions in phase | Same-cohort completions |
|---:|---:|---:|---:|---:|
| 10/s | 120 | 114 | 73 | 73 |
| 25/s | 300 | 290 | 190 | 183 |
| 50/s | 600 | 582 | 383 | 366 |
| 75/s | 900 | 882 | 582 | 548 |
| 100/s | 1,200 | 1,181 | 783 | 731 |
| 125/s | 1,500 | 1,483 | 983 | 914 |
| 150/s | 1,800 | 1,766 | 1,168 | 1,082 |

All 7,428 payment requests eventually returned HTTP 201. There were no business rejections or HTTP errors. The scan ended with one UNKNOWN hold. The financial audit found no duplicate effects, unbalanced movements, missing audit records or negative balances. This short scan does not identify an exact steady-state saturation point.

## F. Evolved sustained workload

The first RabbitMQ run used the original 10-connection Hikari pool. Five contiguous 60-second windows followed 125 seconds of fill. The pool's sampled mean was 10.13 connected and 8.98 busy, with 90.68 estimated SQL calls per offered payment. API CPU averaged 293.85% of one CPU and PostgreSQL 309.58%; memory maxima were 3,419.27 and 1,709.68 MiB. The notification/outbox path added about 15.4 SQL calls per offer relative to the narrowed run. The 10-connection pool saturated while the workers kept all delivery intents moving. No PostgreSQL deadlocks were measured.

| 60-second window | Scheduled starts | HTTP accepted in that cohort before end | Committed completions from all cohorts | Completed/s |
|---|---:|---:|---:|---:|
| Minute 1 | 6,000 | 5,925 | 5,625 | 93.750 |
| Minute 2 | 6,000 | 5,928 | 5,485 | 91.417 |
| Minute 3 | 5,999 | 5,908 | 5,668 | 94.467 |
| Minute 4 | 6,000 | 5,920 | 5,809 | 96.817 |
| Minute 5 | 5,999 | 5,822 | 5,433 | 90.550 |

The client still sent all 42,500 scheduled offers by the end of its open-loop run. The slight starts outside minute boundaries are recorded, not silently normalized. After drain, 42,492 were COMPLETED and eight UNKNOWN with original holds. Two TopUpNet unknowns lack a callback because the mock provider never accepted those submissions. A direct mock status lookup for one AquaCo unknown returned 404 after three status inquiries, confirming that no definitive payment evidence was available. That hold must not be released or captured on a guess. The audited financial counts were zero for duplicate effects, unbalanced movements, missing movement/completion/admission audit, negative customer balance, incorrect wallet buckets and missing notification intents. The broker confirmed and consumed all 42,492 outcome events and sent all 84,984 simulated deliveries. The run **FAILS** the 100-completions/s target across all five minutes and exposes an unresolved-outcome rate of 8/42,500. It is not represented as compliant.

The first broker run used a 10-connection Hikari pool. A controlled configuration-only retry raised it to 20 on a fresh database. That run committed 5,795, 6,136, 5,996, 5,887 and 5,894 completions per minute, averaging 99.027/s. Only minute 2 exceeded the target. At minute 95th percentiles, busy connections ranged from 19 to 21 out of 20, and CPU averaged 284?311% for the API and 312?340% for PostgreSQL. It improved the 10-connection result, but did not pass consistently.

The 20-connection retry completed 42,490/42,500 payments after drain, with ten UNKNOWN holds and no failed capture/release. There were zero duplicate payments, duplicate movements, unbalanced ledger lines, missing audit records, negative balances, incorrect wallet buckets, unauthorized admin actions or bad notification intents. Two TopUpNet UNKNOWN attempts had no callback receipt. The broker confirmed and consumed 42,490 events and sent 84,980 of 84,980 notifications. We retain the UNKNOWN holds pending definitive evidence.

A second configuration-only retry raises the broker profile pool to 32 and the bounded Tomcat worker count to 300, addressing the observed pool maximum and the 6,000-request cohort response tail. The workload and business limits remain the same. Results are recorded below. The phase labels and original anonymous observations support independent recalculation.

## G. Financial and security checks

The SQL verification inspects every payment, quote, status history, movement and notification intent in a consistent database snapshot after each cohort drain. It checks duplicate quotes and keys, one hold and at most one capture or release, movement finalization and zero-sum ledger lines, wallet ownership, balance conservation, nonnegative customer available-balance history, required admission/completion/movement audits, callback evidence/correlation, notification content, missing attempts and unauthorized Admin actions. [The query](../../scripts/performance/strict_checks.sql) is executable. Both baseline and narrowed runs had zero errors on these checks, except narrowed's one disclosed unresolved UNKNOWN. The UNKNOWN retained its hold and had no capture or release. Separate PostgreSQL tests prove idempotent replay, competing spend, duplicate and conflicting callback, recovery races, failed release, audit rollback and commission-once semantics. Broker recovery and report-only reconciliation are proven in `RabbitWorkIT`; it checks zero Payment and movement writes in the latter path.

## H. Required verification and interpretation

| Criterion | Status | Evidence |
|---|---|---|
| 100 payments/s for one minute against mocks, counted as committed completions | **FAIL: not repeatable in every clean run** | Three clean 32-pool/300-thread repeats recorded 6,019, 6,029 and 5,999 completions in the minute (100.317, 100.483 and 99.983/s). Mean 100.261/s; 2/3 runs met the exact threshold. The separate five-minute run ranged from 5,810 to 6,003 per minute. |
| Zero double charges and negative balances | **PASS for measured load and concurrency tests** | 42,500 evolved payments checked, zero duplicate effects or negative available balances. Eight safe UNKNOWN holds remain. |
| 100% audited money movements | **PASS for measured database snapshot** | 42,500 evolved payments, zero unaudited financial movements. |
| Provider outage isolation | **PASS for local mock** | Independent adapters and provider outage tests; real provider behavior unapproved. |
| P95 below 300 ms, numeric P99, user count, error budget | **NOT APPLICABLE** | No such threshold in Student Brief. |

The final report must also disclose result instability, unknown holds, resource pressure and any uncompleted check. No local result proves production capacity or supplies missing instructor/provider approval.
## I. Database and JVM profiles

See each evidence directory's `sql.json`, `plans.txt`, `jfr.txt`, `api.txt`, `db.txt` and `meta.json.gz`. The baseline's fee-account locking query consumed 343,645.55 ms over 27,116 calls. A representative notification eligibility plan scanned 51,548 rows in 18 ms. The DB pool had ten connections, often all busy. The baseline target had 13,665 JFR Hikari-associated parks, while the narrowed target had 2,303. The evolved 10-connection run had 10,825 in its first minute. These are samples, with no claim that parks equal blocked user requests. Profiles and query statements contain no production data.

## J. Confirmed bottlenecks

The shared FEE_INCOME lock serialized independent captures. The lock change removed its recurring write lock without changing the ledger accounting path. The original three mock listeners accepted only five pending TCP connections, with 122 ElectroCo and eight AquaCo listen drops before the queue change. The broker variant added notification/outbox work and held the ten-connection pool near saturation while completed throughput fell below 100/s. A fresh 32-connection pool and 300 Tomcat threads removed pool saturation in the measured repeat, but results remain close to the threshold and one of three clean windows fell one completion short. Clean-run mean pool busy count was 6.6-8.2 of 32; mean API and database CPU were about 229-265% of one CPU and 236-274%, respectively. No evidence supports increasing pool size further as the next optimization. Ambiguous provider submissions remain a reliability finding under load; all observed UNKNOWN outcomes retained their holds and direct mock status checks returned 404.

## K. Optimizations and L. Comparison

| Change | Verification | Measured effect |
|---|---|---|
| First-use-only lock on FEE_INCOME and biller bucket identity | WalletLedgerPostingIT competing transaction and full financial SQL checks | Baseline 4,927 → narrowed 6,001 target-minute commits, with zero duplicate financial effects in either. |
| Pending connection queue of 256 for each mock | Provider tests and /proc/net/netstat observation | Removed the original five-connection accept bottleneck without reducing provider delays. The first broker run still had eight UNKNOWN, so this was not a complete reliability fix. |
| V19 outbox, RabbitMQ and three workers | RabbitWorkIT, 42,492 consumed outcome events and 84,984 delivery attempts | Notification intents drained by the end, while five target minutes missed throughput at ten DB connections. |
| Broker-profile Hikari pool 10 -> 20 -> 32 and Tomcat max threads 300 | Fresh-database repeats and five-minute stress; see final addendum | Three clean one-minute windows averaged 100.261 committed completions/s, with one 99.983/s. The five-minute cumulative-history run averaged 99.19/s and was not a steady pass. |

## M. Financial invariants

The SQL checks and test evidence are described in section G. The first broker run had no duplicate payment key/quote, double capture/release, unbalanced or unaudited movement, negative wallet history, wallet bucket discrepancy, missing authorized admission or completion audit, unauthorized Admin action or missing notification intent. There were eight remaining UNKNOWN holds, including two TopUpNet attempts without callback. Those are disclosed as unresolved outcomes and will be investigated without financially guessing an outcome.

## N. Compliance matrix, O. Limitations and P. Publication

The matrix in section H assigns the present statuses. The broker-enabled five-minute run fails the conservative completed-per-second interpretation. Numerical p95, p99 and concurrency thresholds are absent in the authoritative brief. Local Docker Desktop and mock providers do not establish external-provider capacity. The user's preserved report-only reconciliation boundary prevents an unresolved payment from being resolved by an unapproved settlement-file inference. The benchmark uses a one-host runner and 2,048 synthetic BASIC customers. Repeated cohorts have a larger database than the first run, so their sizes are recorded. The final exact PR #56 SHA, local clean verify, hosted CI status, and any remaining release gates are added after publication. PR #51 stays an independent review. No PR merge, close or final tag is authorized.

## Final 32-connection validation addendum

The broker overlay was increased to Hikari maximum 32 and Tomcat maximum 300 after the 10-connection pool saturated and the 20-connection retry remained inconsistent. Each clean repeat used a new isolated PostgreSQL/RabbitMQ project and volume, the same 2,048 authenticated BASIC users, 18,500 quote cohort, 125-second fill at 100 offers/s, and one 60-second mixed-provider target at 100 offers/s. Normal authentication, fraud checks, wallet holds/captures, audit writes, provider delays, callbacks and outbox delivery remained enabled. HTTP offers were sent once; quote-preparation retries were counted separately. The initial database sizes were 28,726,963, 28,825,267 and 28,759,731 bytes. The Hikari maximum was 32 and Tomcat maximum threads 300 in each.

| Fresh repeat | DB commit timestamps in target wall-clock minute | Completed/s | Target cohort completed after up to 210-second drain | Final UNKNOWN in all 18,500 payments | HTTP p95 | Completion p95 |
|---|---:|---:|---:|---:|---:|---:|
| `repeat32a` | 6,019 | 100.317 | 6,000/6,000 | 0 | 2,085.135 ms | 120,083.446 ms |
| `repeat32b` | 6,029 | 100.483 | 6,000/6,000 | 1 | 2,060.836 ms | 120,167.707 ms |
| `repeat32c` | 5,999 | 99.983 | 5,999/6,000 | 1 | 2,061.346 ms | 120,196.669 ms |
| Mean | 6,015.7 | 100.261 | 5,999.7/6,000 | — | — | — |

All three target windows scheduled and submitted 6,000 requests, with zero HTTP errors or business rejections. HTTP responses within the window were 5,926, 5,930 and 5,930. Each run drained for about 120 seconds because that is the TopUpNet mock callback delay. End-to-end completion p95 therefore includes the required two-minute asynchronous path; HTTP response p95 is reported separately. Two runs passed 100 committed completions/s, and the third missed by one. Since a strict 100/s minimum is not met by all three comparable repeats, the overall performance status remains **FAIL / inconsistent**, even though the aggregate mean is above target. The measurements do not establish a 300-ms response criterion, which the Student Brief never specifies.

Financial snapshots covered 18,500 payments in each repeat. For every run, duplicate quote/key, duplicate or incorrect financial effects, unbalanced/unfinalized movements, missing movement/admission/completion audit, commissions, negative available-balance history, incorrect wallet buckets, notification intents, provider identity, request mismatch and history mismatch counts were zero. Deadlocks were zero. RabbitMQ confirmed and consumed every committed outcome event and sent both notification deliveries for every event (18,500 events/37,000 deliveries in repeats a and b; 18,499/36,998 in repeat c). Repeat a had no unresolved payments. Repeat b had one TopUpNet ambiguous submission whose mock status endpoint returned 404 and no callback receipt; repeat c had one AquaCo ambiguous submission whose mock status endpoint returned 404. Both remain UNKNOWN with original holds and no guessed capture or release. These are safe financial outcomes but reduce completion count. Their existence is retained in the reliability report, not hidden as client error.

In these clean runs Hikari busy-connection means were 8.226, 6.583 and 6.633 out of 32; sampled maxima were 21, 21 and 15. PostgreSQL lock waiters averaged 0.071, 0.083 and 0.053, with zero deadlocks. Estimated total SQL calls were 94.20, 94.01 and 94.00 per offered payment, including observer/background work. Mean API CPU was 264.876%, 243.942% and 228.848%; PostgreSQL CPU was 274.481%, 249.143% and 236.133% of one logical CPU. Heap/cgroup memory and JFR summaries are in the exported directories. Pool saturation no longer appears to explain the remaining single-payment variation, and there is insufficient evidence for further pool-size escalation. These are local-host results, not a production capacity guarantee.

The separate five-minute 32/300 run used the same RabbitMQ stack but began with a cumulative 522,712,755-byte database containing earlier diagnostic cohorts. Its five 60-second windows committed 6,003, 5,973, 5,982, 5,810 and 5,989 payments: 99.19/s average, with only the first minute above 100/s. It drained to 42,495 COMPLETED and five UNKNOWN of 42,500, after 125 seconds of fill and approximately 120 seconds of callback/drain time. It had zero duplicate financial effects, imbalance, unaudited movement, negative balance, bad wallet bucket, missing notification intent, bad provider identity or missing callback evidence, and all 42,495 outbox events were consumed with 84,990 deliveries. The five UNKNOWN holds remain safe unresolved outcomes. Because the starting database was much larger than the fresh-repeat databases, this stress run is reported separately and is not used as the primary three-run compliance comparison.

The results and profile evidence are allowlist exports under `performance/repeat32a`, `repeat32b`, `repeat32c` and `final32`. Each includes rates, summary, PostgreSQL samples and query totals, container CPU/memory samples, metadata and JFR window summary. Full request identities and JFR recordings remain outside version control. Reproduce each clean repeat by starting a fresh strict stack with the broker overlay, seeding once, preparing `repeat <name> <offset>`, running `strict_run.py <name>`, `strict_report.py <name>`, capturing the 125-185 second API JFR window, exporting via `strict_export.py`, then tearing down that named isolated project. Commands and harness behavior are documented above.
