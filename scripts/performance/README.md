# E17 payment load run

This harness offers 100 real `POST /api/v1/payments` requests per second for 60 seconds against a local disposable Compose stack. It uses 1,202 distinct BASIC customers, including 10 excluded warm-up payments, so no customer exceeds the configured five-attempt rolling-window threshold. Registration and login use the public routes; inquiries use ElectroCo, AquaCo and TopUpNet; payment outcomes use the real adapters and mocks. Setup, funding, quote creation, and warm-up are excluded from the measured window. Balanced, audited seed funding is inserted only into the fresh disposable database.

The Compose overlay extends quote lifetime to 30 minutes so all prepared quotes remain valid through setup and the timed workload. Business limits, fraud threshold, payment admission, wallet ledger, audit and provider calls stay enabled. The database pool uses the repository default; the result therefore reports that configuration as measured.

## Windows PowerShell

Use a fresh, unique project name beginning with `paylink-e17-`. Choose unused loopback ports and a new mock-only callback secret for each run.

```powershell
$env:POSTGRES_DB = 'paylink_perf'
$env:POSTGRES_USER = 'paylink_perf'
$env:POSTGRES_PASSWORD = 'local-e17-only'
$env:POSTGRES_PORT = '25432'
$env:PAYLINK_API_PORT = '28080'
$env:ELECTROCO_MOCK_PORT = '28081'
$env:CARD_PROVIDER_MOCK_PORT = '28082'
$env:TOPUPNET_MOCK_CALLBACK_SECRET = [guid]::NewGuid().ToString('N')
$env:TOPUPNET_CALLBACK_DELAY_SECONDS = '0'
$project = 'paylink-e17-local-20261218'
$compose = @('-p', $project, '-f', 'docker-compose.yml', '-f', 'docker-compose.mocks.yml', '-f', 'scripts/performance/docker-compose.e17.yml')
docker compose @compose up --build --detach --wait --wait-timeout 300
python scripts/performance/e17_payment_load.py --project $project --api-base-url http://127.0.0.1:28080 --output target/e17-performance-results.json
docker compose @compose down --volumes --remove-orphans
```

The script refuses non-loopback APIs, non-`paylink-e17-*` project names, and databases containing existing accounts. It retries only transient quote-setup failures (and reports the count); payment POSTs are never retried. It reports the offered and received rates, accepted rate, p50/p95/p99 response times, final payment states, movement audit coverage, movement counts, and financial invariant checks. Do not use a project name associated with another developer's stack.

## Strict, commit-timed validation

Use a clean disposable checkout with Java 27, Docker Desktop (Linux containers, Compose with !override), Python 3.11+ and PowerShell. The strict script reserves only project `paylink-strict-27432` and loopback ports 27432 and 27880. Use a fresh project for each substantial workload to avoid daily limits. Never run these fixtures against a shared instance. The benchmark database enables commit timestamps and pg_stat_statements. The measurement harness resets statement statistics there.

```powershell
.\mvnw.cmd -B clean verify
python -m pip install "psycopg[binary]==3.2.9"
python -m unittest discover -s scripts/performance
.\scripts\performance\strict_stack.ps1 up -Broker
python scripts/performance/strict_fixture.py seed
python scripts/performance/strict_fixture.py sustain evolved 0
python scripts/performance/strict_run.py evolved
python scripts/performance/strict_report.py evolved
python scripts/performance/strict_export.py target/strict/evolved evidence/evolved
.\scripts\performance\strict_stack.ps1 down
```

Check exit codes at every step. On an interrupted run keep the private stack until diagnosis is complete and then invoke down. It removes this project's disposable data and generated fixture files. Do not copy tokens, .env files, JFR recordings, JVM crash reports, Docker logs or requests.json into a report. Evidence exports contain an allowlist of observations only. If restarting a cohort, use a unique lower-case alphanumeric name. Keep the name identical in all four Python calls. The last fixture argument is a rotation offset for the 2,048 accounts. Seed only once on a fresh database. The driver checks quote expiration before starting.

| Fixture mode | Offered schedule |
|---|---|
| scan | 4 s prime, 8 s per biller at 40/s, 12 s each at 10, 25, 50, 75, 100, 125 and 150/s |
| repeat | 125 s pipeline fill, one 60 s window at 100/s |
| sustain | 125 s pipeline fill, five consecutive 60 s windows at 100/s |
| headroom | 125 s fill and three 60 s windows at 110/s |
| margin | 125 s fill and one 60 s window at 110/s |

For the pre-change comparison, build revision ade8168 and copy the strict harness from this branch including the Compose override. Omit -Broker on the original and lock-only revisions. The quote TTL is 30 minutes only for population. Stop other local builds before load, keep clocks synchronized and supply valid synthetic mock credentials through the stack helper. Setup retries are counted separately. A 320-thread open-loop client submits each payment once. Stop conditions are checked at phase boundaries. With more than 450 outstanding responses or excessive HTTP 5xx / transport errors the rest of the plan is recorded as dropped. An aborted phase, pending outcomes or missing samples require review.

### Data dictionary

* `meta.json.gz` records phases, initial database bytes/version/durability, quote retries, PostgreSQL epoch origin, minimum round-trip clock calibration before/after and samples. Each sample is database time, connected sessions, non-idle sessions, sessions waiting for locks, ungranted locks, longest current transaction seconds, cumulative deadlocks and filtered pg_stat_statements call count. The observer is excluded from session counts. Monitoring and background jobs affect SQL estimates.
* `anonymous.json.gz` is an array of rows. Positions 0 to 13 are index, phase, provider index (0 ElectroCo, 1 AquaCo, 2 TopUpNet), due time, POST start, HTTP finish, HTTP status (0 for client error), returned state, last database state, dispatch commit, completion commit, acceptance or outcome observation, callback receipt commit, hold commit. Times are seconds relative to origin. Missing events use null. No real identities are needed.
* `rates.json` reports wall-clock rates over half-open windows. The counts prefixed cohort restrict the events to offers scheduled in that phase. Prior cohorts can supply wall-clock completions. For individual providers use the cohort results. A response after the boundary does not become a response inside the window. `all_measured` excludes fill and drain.
* `summary.json` records SQL checks, final states and distributions by offer cohort. Percentiles use nearest rank. Completion latency runs from actual client start to the database commit of COMPLETED. Provider latency approximates dispatch commit to application observation and includes local handling. For TopUpNet that measures acceptance. Callback completion is in the separate completion distribution. The notification queue covers this experiment only. Pipeline depth counts admitted holds still awaiting successful completion. Drain is time to the last observed completion beyond a phase end. A nonzero pending count means this is a lower bound. HTTP 201 does not prove capture.
* `api.txt` and `db.txt` hold cgroup time, CPU microseconds and memory bytes. 100% is one logical CPU. `sql.json` lists normalized query prefixes with calls, total ms and maximum ms before drain. Lock samples include only logged acquisitions above 10 ms. A null distribution has no observations. For a JVM summary stop only the fixture API after drain, copy /tmp/strict.jfr locally and run `java scripts/performance/ProfileWindow.java FILE START_EPOCH SECONDS` before teardown. The profile has a rolling size limit.
* Run `strict_report.py` before down. It reads the payment history, wallet and audit evidence in one PostgreSQL snapshot. A nonzero unresolved count requires investigation even with zero ledger discrepancies. This is a customer-only success workload. Exercise deliberate failures, agent commissions and duplicate/race cases in the separate verification suite.
