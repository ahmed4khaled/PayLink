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
