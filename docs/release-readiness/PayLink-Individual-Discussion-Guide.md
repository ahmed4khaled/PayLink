# PayLink Individual Discussion Guide

The brief grades each student alone. Each guide gives one 20-minute live change with a test and a 10-minute explanation. These are preparation exercises, not completed examinations or formal leadership assignments. Use a fresh branch or temporary worktree and do not alter the shared final candidate during the discussion.

## Ahmed — Payments, architecture, and delivery

**Live change (20 minutes):** Add a deterministic test for an additional provider response that is ambiguous. Make sure it keeps the payment `UNKNOWN`, leaves the original hold in place, and creates no capture or release. Implement the smallest provider-adapter or mapping change needed only if the existing contract does not already prove it.

**Expected evidence:** One focused test, a clear provider-evidence boundary, a no-double-effect assertion, and explanation of why status 404 cannot resolve the result.

**Questions (10 minutes):** Explain idempotent admission, the eight-state graph, why provider calls run outside the hold transaction, transactional outbox guarantees and limits, and the measured NFR-02 result. Describe ADR-001/002/006 choices and a safe rollback preserving V19 and durable volumes.

## Basmala — Catalog, fees, providers, and reconciliation

**Live change (20 minutes):** Add a small fixed-fee or percentage/minimum `FeeRule` variant with exact-decimal tests, including rounding and invalid input. Keep catalog configuration and provider contract boundaries intact.

**Expected evidence:** A unit test showing principal, fee, total, and currency, with no floating point. If a live provider-extension exercise is assigned instead, add a mock adapter through `BillerAdapter`/router and prove Payment code is unchanged.

**Questions (10 minutes):** Explain fee and promotion selection, adapter validation, callback deduplication, what the V2 mock boundary includes, and why reconciliation only reports findings. State exactly which authority and file-revision decisions E13/E14 leave unresolved.

## Sama — Accounts, wallet, and verification

**Live change (20 minutes):** Add a wallet regression for a competing hold or an agent-cash transfer replay. Prove the balanced movements, idempotent key, and nonnegative available balance using the existing PostgreSQL test style.

**Expected evidence:** The test exercises database transactions/locking and derives balances from ledger postings. Any implementation change preserves audit linkage and does not write a cached balance.

**Questions (10 minutes):** Explain account/session ownership, available versus held balance, hold/capture/release, database lock ordering, audit rollback, migration upgrade checks, and what coverage metric CI actually enforces.

## Shared examination practice

Each teammate should identify one authored commit, its test, one rejected or corrected AI suggestion, and one remaining limitation they can explain. Do not claim a prompt, approval, or test run that the repository evidence does not support.
