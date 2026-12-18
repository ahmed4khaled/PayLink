# PayLink Performance and Financial-Invariant Report

**Historical E17 HTTP result.** The [strict performance validation](Strict-Performance-Validation-Report.md) supersedes any claim that eventual completion proves 100 committed completions inside the minute. It includes five-minute PostgreSQL commit windows, financial checks and current bottleneck evidence.

**Requirement:** Student Brief §3.3, NFR-02 — 100 payments/second sustained for one minute against mock billers.
**Execution date:** 18 December 2026
**Implementation:** [`scripts/performance/e17_payment_load.py`](../../scripts/performance/e17_payment_load.py), [run instructions](../../scripts/performance/README.md), [final raw JSON](e17-performance-results.json).

## Method

- Built the candidate API and ran it with PostgreSQL 17, ElectroCo V1, AquaCo and TopUpNet mocks in a unique Docker Compose project bound to loopback ports. The callback secret and database password were ephemeral local test values.
- Registered and authenticated 1,202 BASIC customers using the public HTTP routes. Every user received balanced, audited synthetic card top-up funding in the disposable database. Provider quotes were created through authenticated inquiry HTTP routes; 10 successful payment POSTs then warmed the API and are excluded from the measured minute.
- Timed 6,000 distinct payment POSTs at a 10 ms interval over 60 seconds. The run alternated evenly among ElectroCo, AquaCo and TopUpNet, used actual provider adapters/mocks, kept the business limit and fraud checks enabled, and never retried a payment POST. Each account had at most five total attempts including warm-up.
- The Compose overlay only extends quote lifetime so prepared quotes remain valid; it does not change payment policy or persistence. Provider quote preparation had a capped retry for transient 502/503/504 errors, before the timed window. Final setup needed three retries across 6,010 quotes.
- After response collection, the harness allowed up to 90 seconds for asynchronous outcomes, then queried PostgreSQL for final states, movement types, payment and movement audit links, balanced postings, duplicate effects/commissions and negative customer balances.
- Each uniquely named Compose project and its database volume was removed after metrics were captured. Existing developer containers were not stopped or modified.

## Measured results

| Run | Measurement | Client throughput / latency | Database result |
|---|---|---|---|
| Baseline, no warm-up | 6,000 payment POSTs; 60 s; 1,200 users | 6,000 starts and accepts within window (HTTP 201); **100.000 accepted/s**; p50 47.0 ms, p95 2,063.0 ms, p99 2,111.4 ms, mean 710.4 ms; all starts on time | 6,000 `COMPLETED`; 6,000 HOLD + 6,000 CAPTURE; 0 missing payment audit, unbalanced movement, duplicate effect, duplicate commission or negative wallet |
| Audit-traced repeat | 6,000 timed POSTs; 60 s; 1,200 users | 5,999 starts/accepts within window; one started just after the boundary; **99.983/s**; p50 52.2 ms, p95 2,069.3 ms, p99 2,100.8 ms, mean 713.3 ms | All 6,000 completed; 12,000 payment movements; 0 missing movement audit; all financial invariant counts zero |
| Warm-up repeat; [raw JSON](e17-performance-results.json) | 10 excluded warm-up + 6,000 timed POSTs; 60 s; 1,202 users | 5,999 starts/accepts within window; one started just after the boundary; **99.983/s**; p50 128.6 ms, p95 2,338.5 ms, p99 3,356.8 ms, mean 878.8 ms | All 6,010 completed; 12,020 HOLD + CAPTURE movements; 0 payment/movement audits missing; 0 unbalanced postings, duplicate effects/commissions, or negative wallets |

## Decision and limits

The target was reached exactly in the baseline run. Two repeated audit-traced runs were 0.017% below the strict target because one client start fell just beyond the 60-second boundary; all requests eventually completed. Report the target as **demonstrated once, with repeatability/headroom not established**. A stable runner or a separate explicitly margin-loaded run is needed before claiming a sustained operating capacity.

The last run's 3 transient quote-setup retries happened before measurement and are separately reported. They are not hidden payment failures or timed requests. The database is the repository's PostgreSQL 17 Compose service and uses its normal application pool settings. There is no production-provider, external network, shared-host, or hardware-sizing claim in this evidence. Latencies include local HTTP, API processing, database work, and mock biller handling, but not mobile network or real provider latency.

## Reproduction

Follow [the E17 README](../../scripts/performance/README.md) with an unused project name and free loopback ports. Defaults generate 1,202 users, 10 warm-up payments and 6,000 timed payment requests. The JSON report is produced at `target/e17-performance-results.json`; the checked-in JSON is the final audited warm-up repeat.
