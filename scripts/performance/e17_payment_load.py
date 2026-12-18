"""Run the E17 100 payment/second workload against a local disposable Compose stack.

The setup uses real registration, login, inquiry, payment and provider routes. It seeds
balanced, audited card-funding ledger entries in the disposable database so account setup
does not consume the timed workload. A small payment warm-up is excluded before the
measured window. All endpoints must be loopback-only.
"""

from __future__ import annotations

import argparse
import json
import math
import secrets
import statistics
import subprocess
import time
import uuid
from concurrent.futures import ThreadPoolExecutor, as_completed
from decimal import Decimal
from urllib.error import HTTPError, URLError
from urllib.parse import urlparse
from urllib.request import Request, urlopen


PROVIDERS = ("ElectroCo", "AquaCo", "TopUpNet")
FUNDING_AMOUNT = Decimal("750.00")
FRAUD_MAX_ATTEMPTS = 5
COMPOSE_FILES = ("docker-compose.yml", "docker-compose.mocks.yml", "scripts/performance/docker-compose.e17.yml")


class LoadFailure(RuntimeError):
    """A fixture or performance request failed in a measurable way."""


def api_call(base_url: str, method: str, path: str, body: dict | None = None,
             token: str | None = None, timeout: float = 30.0) -> tuple[int, dict]:
    headers = {"Accept": "application/json"}
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body, separators=(",", ":")).encode("utf-8")
    if token:
        headers["Authorization"] = "Bearer " + token
    request = Request(base_url + path, data=data, headers=headers, method=method)
    try:
        with urlopen(request, timeout=timeout) as response:
            return response.status, json.loads(response.read())
    except HTTPError as error:
        try:
            payload = json.loads(error.read())
        except (UnicodeDecodeError, json.JSONDecodeError):
            payload = {}
        return error.code, payload if isinstance(payload, dict) else {}
    except (URLError, TimeoutError, OSError) as error:
        raise LoadFailure(type(error).__name__) from error


def compose_sql(project: str, database: str, username: str, statement: str) -> str:
    command = ["docker", "compose", "-p", project]
    for compose_file in COMPOSE_FILES:
        command.extend(("-f", compose_file))
    command.extend(("exec", "-T", "db", "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                    "-U", username, "-d", database))
    result = subprocess.run(command, input=statement, capture_output=True, text=True, timeout=90, check=False)
    if result.returncode:
        raise LoadFailure("fixture database command failed: " + result.stderr.strip()[-500:])
    return result.stdout.strip()


def seed_catalog(project: str, database: str, username: str, run_tag: str) -> dict[str, str]:
    rows: dict[str, tuple[str, str]] = {}
    statements = ["BEGIN;"]
    for provider in PROVIDERS:
        biller_id, service_id, fee_id = (str(uuid.uuid4()) for _ in range(3))
        service_code = f"e17-{provider.lower()}-{run_tag}"
        statements.extend((
            f"INSERT INTO billers (biller_id, code, display_name) VALUES ('{biller_id}', '{provider}', 'E17 {provider}');",
            f"INSERT INTO biller_services (service_id, biller_id, provider_service_code, display_name) "
            f"VALUES ('{service_id}', '{biller_id}', '{service_code}', 'E17 {provider} service');",
            f"INSERT INTO service_input_fields (service_id, field_name, required, max_length) "
            f"VALUES ('{service_id}', 'meterNumber', true, 32);",
            f"INSERT INTO fee_rules (fee_rule_id, service_id, kind, fixed_fee) "
            f"VALUES ('{fee_id}', '{service_id}', 'FIXED', 2.50);",
        ))
        rows[provider] = (service_id, service_code)
    statements.append("COMMIT;")
    compose_sql(project, database, username, "\n".join(statements))
    return {provider: item[0] for provider, item in rows.items()}


def seed_funding(project: str, database: str, username: str, run_tag: str,
                 account_ids: list[str]) -> list[str]:
    account_values = ",".join("'" + account_id + "'" for account_id in account_ids)
    rows = compose_sql(project, database, username, f"""
        SELECT a.normalized_phone, a.account_id, w.wallet_id, la.ledger_account_id
        FROM accounts a JOIN wallets w USING (account_id)
        JOIN ledger_accounts la USING (wallet_id)
        WHERE a.account_id IN ({account_values}) AND la.kind = 'AVAILABLE'
        ORDER BY a.normalized_phone;
    """)
    accounts = [line.split("|") for line in rows.splitlines() if line]
    if len(accounts) != len(account_ids) or any(len(row) != 4 for row in accounts):
        raise LoadFailure(f"expected {len(account_ids)} funded customer wallets, found {len(accounts)}")

    clearing_id = str(uuid.uuid4())
    funding_rows = []
    account_ids = []
    for phone, account_id, wallet_id, available_id in accounts:
        account_ids.append(account_id)
        funding_rows.append((account_id, wallet_id, available_id, str(uuid.uuid4()), str(uuid.uuid4()),
                             str(uuid.uuid4())))
    values = ",\n".join("('" + "','".join(row) + "')" for row in funding_rows)
    statement = f"""
        BEGIN;
        INSERT INTO ledger_accounts (ledger_account_id, kind, system_code)
        VALUES ('{clearing_id}', 'CARD_CLEARING', 'E17_CLEARING.{run_tag}');
        CREATE TEMP TABLE e17_funding (
            account_id uuid, wallet_id uuid, available_id uuid,
            top_up_id uuid, movement_id uuid, correlation_id uuid
        ) ON COMMIT DROP;
        INSERT INTO e17_funding VALUES {values};
        INSERT INTO top_ups (top_up_id, destination_wallet_id, kind, merchant_reference, amount, status)
        SELECT top_up_id, wallet_id, 'CARD_TOP_UP', 'e17-{run_tag}-' || top_up_id::text,
               {FUNDING_AMOUNT}, 'CONFIRMED' FROM e17_funding;
        INSERT INTO financial_movements (movement_id, operation_key, wallet_id, kind, top_up_id)
        SELECT movement_id, 'e17-funding:' || movement_id::text, wallet_id, 'CARD_TOP_UP', top_up_id
        FROM e17_funding;
        INSERT INTO ledger_entries (movement_id, line_no, ledger_account_id, signed_amount)
        SELECT movement_id, 1, '{clearing_id}', -{FUNDING_AMOUNT} FROM e17_funding
        UNION ALL
        SELECT movement_id, 2, available_id, {FUNDING_AMOUNT} FROM e17_funding;
        UPDATE financial_movements movement SET finalized = true
        FROM e17_funding funding WHERE movement.movement_id = funding.movement_id;
        INSERT INTO audit_log_entries (fact_id, actor_type, actor_account_id, action, reason_code,
            source_module, object_reference, occurred_at, correlation_id, movement_id)
        SELECT gen_random_uuid(), 'AUTHENTICATED', account_id, 'CARD_TOP_UP', 'E17_FIXTURE_FUNDING',
            'WALLET', top_up_id::text, CURRENT_TIMESTAMP, correlation_id, movement_id
        FROM e17_funding;
        COMMIT;
    """
    compose_sql(project, database, username, statement)
    return account_ids


def percentile(values: list[float], percentile_value: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    index = max(0, math.ceil(percentile_value * len(ordered)) - 1)
    return round(ordered[index], 3)


def snapshot(project: str, database: str, username: str, account_ids: list[str]) -> dict:
    account_list = ",".join("'" + value + "'" for value in account_ids)
    status_rows = compose_sql(project, database, username, f"""
        SELECT status, count(*) FROM payments WHERE payer_account_id IN ({account_list})
        GROUP BY status ORDER BY status;
    """)
    movement_rows = compose_sql(project, database, username, f"""
        SELECT movement.kind, count(*) FROM financial_movements movement
        JOIN payments payment ON payment.payment_id = movement.payment_id
        WHERE payment.payer_account_id IN ({account_list})
        GROUP BY movement.kind ORDER BY movement.kind;
    """)
    scalar = compose_sql(project, database, username, f"""
        WITH test_payments AS (
            SELECT * FROM payments WHERE payer_account_id IN ({account_list})
        )
        SELECT
          (SELECT count(*) FROM test_payments),
          (SELECT count(*) FROM test_payments payment WHERE NOT EXISTS (
             SELECT 1 FROM audit_log_entries audit WHERE audit.source_module = 'PAYMENT'
               AND audit.object_reference = payment.payment_id::text)),
          (SELECT count(*) FROM financial_movements movement
             JOIN test_payments payment USING (payment_id)
             WHERE NOT EXISTS (SELECT 1 FROM audit_log_entries audit
                               WHERE audit.movement_id = movement.movement_id)),
          (SELECT count(*) FROM (SELECT movement.movement_id FROM financial_movements movement
             JOIN ledger_entries entry USING (movement_id) GROUP BY movement.movement_id
             HAVING sum(entry.signed_amount) <> 0) unbalanced),
          (SELECT count(*) FROM (SELECT movement.payment_id, movement.kind
             FROM financial_movements movement JOIN test_payments payment USING (payment_id)
             WHERE movement.kind IN ('HOLD', 'CAPTURE', 'RELEASE', 'COMMISSION')
             GROUP BY movement.payment_id, movement.kind HAVING count(*) > 1) duplicate_effects),
          (SELECT count(*) FROM (SELECT wallet.wallet_id FROM wallets wallet
             JOIN ledger_accounts ledger ON ledger.wallet_id = wallet.wallet_id AND ledger.kind = 'AVAILABLE'
             JOIN ledger_entries entry USING (ledger_account_id)
             WHERE wallet.account_id IN ({account_list})
             GROUP BY wallet.wallet_id HAVING sum(entry.signed_amount) < 0) negative_wallets),
          (SELECT count(*) FROM (SELECT award.payment_id FROM commission_awards award
             JOIN test_payments payment USING (payment_id)
             GROUP BY award.payment_id HAVING count(*) > 1) duplicate_commissions);
    """)
    numbers = [int(item) for item in scalar.split("|")]
    return {
        "states": {line.split("|")[0]: int(line.split("|")[1]) for line in status_rows.splitlines() if line},
        "movements": {line.split("|")[0]: int(line.split("|")[1]) for line in movement_rows.splitlines() if line},
        "payment_count": numbers[0],
        "payments_missing_audit": numbers[1],
        "payment_movements_missing_audit": numbers[2],
        "unbalanced_movements": numbers[3],
        "duplicate_financial_effects": numbers[4],
        "negative_customer_wallets": numbers[5],
        "duplicate_commissions": numbers[6],
    }


def run(args: argparse.Namespace) -> dict:
    if not args.project.startswith("paylink-e17-"):
        raise LoadFailure("project must start with 'paylink-e17-' to protect unrelated Compose data")
    parsed = urlparse(args.api_base_url)
    if parsed.scheme != "http" or parsed.hostname not in {"127.0.0.1", "localhost", "::1"}:
        raise LoadFailure("API base URL must use HTTP loopback")
    total_requests = args.requests + args.warmup_requests
    if args.users < math.ceil(total_requests / FRAUD_MAX_ATTEMPTS):
        raise LoadFailure("use at least one distinct customer per five payment attempts")
    database = args.db_name
    run_tag = secrets.token_hex(4)
    base_url = args.api_base_url.rstrip("/") + "/api/v1/"
    existing_accounts = compose_sql(args.project, database, args.db_user,
                                    "SELECT count(*) FROM accounts;")
    if existing_accounts != "0":
        raise LoadFailure("performance run requires its own fresh database with no existing accounts")
    services = seed_catalog(args.project, database, args.db_user, run_tag)
    quote_retries = 0

    phone_start = secrets.randbelow(90_000_000)
    users = []
    for index in range(args.users):
        phone = "010" + str(phone_start + index).zfill(8)
        users.append({"phone": phone, "name": f"E17-{run_tag}-{index:04d}",
                      "password": secrets.token_urlsafe(24), "token": "",
                      "quotes": [None] * (total_requests // args.users)})

    def register_and_login(user: dict) -> None:
        status, registered = api_call(base_url, "POST", "accounts",
                                      {"fullName": user["name"], "phoneNumber": user["phone"],
                                       "password": user["password"]})
        if status not in (200, 201) or not registered.get("accountId"):
            raise LoadFailure(f"customer registration returned HTTP {status}")
        status, response = api_call(base_url, "POST", "auth/login",
                                    {"phoneNumber": user["phone"], "password": user["password"]})
        if status != 200 or not response.get("accessToken"):
            raise LoadFailure(f"customer login returned HTTP {status}")
        user["token"] = response["accessToken"]
        user["account_id"] = registered["accountId"]

    print(f"Fixture setup: registering {len(users)} BASIC customers", flush=True)
    with ThreadPoolExecutor(max_workers=args.setup_workers) as pool:
        futures = [pool.submit(register_and_login, user) for user in users]
        for completed, future in enumerate(as_completed(futures), start=1):
            future.result()
            if completed % 100 == 0:
                print(f"  registered/logged in {completed}/{len(users)}", flush=True)

    account_ids = seed_funding(args.project, database, args.db_user, run_tag,
                               [user["account_id"] for user in users])
    if len(account_ids) != len(users):
        raise LoadFailure("the financial fixture did not create one wallet per customer")

    print(f"Fixture setup: creating {total_requests} provider quotes", flush=True)
    quote_jobs = []
    for request_index in range(total_requests):
        user_index = request_index % len(users)
        slot = request_index // len(users)
        provider = PROVIDERS[(user_index + slot) % len(PROVIDERS)]
        meter = f"e17-{run_tag}-{user_index:04d}-{slot:02d}"
        quote_jobs.append((user_index, slot, provider, meter))

    def create_quote(job: tuple[int, int, str, str]) -> tuple[int, int, dict, int]:
        user_index, slot, provider, meter = job
        retries = 0
        while True:
            try:
                status, response = api_call(base_url, "POST", "payments/inquiries",
                                            {"serviceId": services[provider],
                                             "subscriberFields": {"meterNumber": meter}},
                                            users[user_index]["token"])
            except LoadFailure:
                if retries >= args.fixture_retries:
                    raise
                retries += 1
                time.sleep(min(.25 * retries, 1.0))
                continue
            if status in (200, 201) and response.get("quoteId"):
                break
            if status not in (502, 503, 504):
                raise LoadFailure(f"{provider} quote for customer {user_index} returned HTTP {status}")
            if retries >= args.fixture_retries:
                raise LoadFailure(f"{provider} quote for customer {user_index} failed after retries")
            retries += 1
            time.sleep(min(.25 * retries, 1.0))
        return user_index, slot, {"quote_id": response["quoteId"],
                                  "provider": provider, "meter": meter}, retries

    with ThreadPoolExecutor(max_workers=args.setup_workers * 2) as pool:
        futures = [pool.submit(create_quote, job) for job in quote_jobs]
        for completed, future in enumerate(as_completed(futures), start=1):
            user_index, slot, quote, retries = future.result()
            users[user_index]["quotes"][slot] = quote
            quote_retries += retries
            if completed % 500 == 0:
                print(f"  prepared {completed}/{total_requests} quotes", flush=True)

    duration = args.requests / args.rate
    warmup_results = []

    def submit(index: int, due_at: float, window_origin: float) -> dict:
        user_index = index % len(users)
        slot = index // len(users)
        user = users[user_index]
        quote = user["quotes"][slot]
        actual_start = time.perf_counter()
        try:
            status, response = api_call(base_url, "POST", "payments",
                                        {"quoteId": quote["quote_id"],
                                         "idempotencyKey": str(uuid.uuid4())}, user["token"])
            return {"index": index, "scheduled": due_at - window_origin,
                    "started": actual_start - window_origin,
                    "latency_ms": round((time.perf_counter() - actual_start) * 1000, 3),
                    "http_status": status, "state": response.get("state"),
                    "reference": response.get("reference"), "provider": quote["provider"]}
        except LoadFailure as error:
            return {"index": index, "scheduled": due_at - window_origin,
                    "started": actual_start - window_origin,
                    "latency_ms": round((time.perf_counter() - actual_start) * 1000, 3),
                    "http_status": 0, "state": None, "error": str(error),
                    "provider": quote["provider"]}

    if args.warmup_requests:
        warmup_start = time.perf_counter() + 0.2
        print(f"Warm-up: {args.warmup_requests} payment POSTs, excluded from measurement", flush=True)
        with ThreadPoolExecutor(max_workers=min(args.workers, args.warmup_requests)) as pool:
            warmup_futures = [pool.submit(submit, index, warmup_start + index / args.rate, warmup_start)
                              for index in range(args.warmup_requests)]
            warmup_results = [future.result() for future in as_completed(warmup_futures)]
        if any(row["http_status"] not in (200, 201) or row.get("state") == "REJECTED"
               for row in warmup_results):
            raise LoadFailure("payment warm-up did not complete successfully")
        time.sleep(2.0)

    observation_start = time.perf_counter() + 2.0
    print(f"Timed workload: {args.requests} payment POSTs at {args.rate}/s for {duration:.0f}s",
          flush=True)
    results = []
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = []
        for measured_index in range(args.requests):
            index = args.warmup_requests + measured_index
            due_at = observation_start + measured_index / args.rate
            delay = due_at - time.perf_counter()
            if delay > 0:
                time.sleep(delay)
            futures.append(pool.submit(submit, index, due_at, observation_start))
        for completed, future in enumerate(as_completed(futures), start=1):
            results.append(future.result())
            if completed % 1000 == 0:
                print(f"  responses collected {completed}/{args.requests}", flush=True)
    response_finish = time.perf_counter()

    received_in_window = [row for row in results if 0 <= row["started"] < duration]
    offered_accepted = [row for row in received_in_window if row["http_status"] in (200, 201)
                       and row.get("state") != "REJECTED"]
    response_times = [row["latency_ms"] for row in received_in_window]
    pending_states = {"FUNDS_HELD", "SENT_TO_BILLER", "UNKNOWN"}
    outcome_deadline = time.monotonic() + args.outcome_wait_seconds
    metrics = snapshot(args.project, database, args.db_user, account_ids)
    while set(metrics["states"]) & pending_states and time.monotonic() < outcome_deadline:
        time.sleep(3)
        metrics = snapshot(args.project, database, args.db_user, account_ids)

    http_counts: dict[str, int] = {}
    for row in received_in_window:
        code = str(row["http_status"])
        http_counts[code] = http_counts.get(code, 0) + 1
    results_by_provider = {provider: sum(1 for row in received_in_window if row["provider"] == provider)
                           for provider in PROVIDERS}
    report = {
        "workload": {"target_requests": args.requests, "target_rate_per_second": args.rate,
                     "observation_seconds": duration, "distinct_customers": args.users,
                     "providers": results_by_provider,
                     "timed_customer_attempts_per_minute": args.requests / args.users,
                     "total_customer_attempts_per_minute": total_requests / args.users,
                     "warmup_payment_requests_excluded": args.warmup_requests,
                     "fraud_threshold_attempts": FRAUD_MAX_ATTEMPTS},
        "fixture_setup": {"successful_provider_quotes": total_requests,
                          "transient_quote_retries": quote_retries,
                          "max_retries_per_quote": args.fixture_retries,
                          "warmup_http_successes": sum(1 for row in warmup_results
                                                        if row["http_status"] in (200, 201))},
        "client_measurements": {
            "payment_requests_started_in_window": len(received_in_window),
            "offered_rate_per_second": round(args.requests / duration, 3),
            "received_rate_per_second": round(len(received_in_window) / duration, 3),
            "accepted_in_window": len(offered_accepted),
            "accepted_rate_per_second": round(len(offered_accepted) / duration, 3),
            "http_status_counts": http_counts,
            "response_ms": {"p50": percentile(response_times, .50), "p95": percentile(response_times, .95),
                            "p99": percentile(response_times, .99),
                            "mean": round(statistics.fmean(response_times), 3) if response_times else 0.0},
            "workload_completion_seconds_from_start": round(response_finish - observation_start, 3),
            "late_started_requests": sum(1 for row in results if row["started"] >= duration),
            "unexpected_client_errors": sum(1 for row in results if row["http_status"] == 0),
        },
        "database_after_outcome_wait": metrics,
        "financial_invariants_pass": all(metrics[key] == 0 for key in (
            "payments_missing_audit", "payment_movements_missing_audit", "unbalanced_movements",
            "duplicate_financial_effects", "negative_customer_wallets", "duplicate_commissions")),
    }
    print(json.dumps(report, indent=2, sort_keys=True), flush=True)
    if args.output:
        with open(args.output, "w", encoding="utf-8") as stream:
            json.dump(report, stream, indent=2, sort_keys=True)
    return report


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--project", required=True)
    parser.add_argument("--db-name", default="paylink_perf")
    parser.add_argument("--db-user", default="paylink_perf")
    parser.add_argument("--requests", type=int, default=6000)
    parser.add_argument("--rate", type=int, default=100)
    parser.add_argument("--users", type=int, default=1202)
    parser.add_argument("--warmup-requests", type=int, default=10)
    parser.add_argument("--setup-workers", type=int, default=16)
    parser.add_argument("--workers", type=int, default=256)
    parser.add_argument("--outcome-wait-seconds", type=int, default=90)
    parser.add_argument("--fixture-retries", type=int, default=3)
    parser.add_argument("--output")
    args = parser.parse_args()
    if min(args.requests, args.rate, args.users, args.setup_workers, args.workers) <= 0 \
            or min(args.fixture_retries, args.warmup_requests) < 0:
        parser.error("request, rate, customer and worker counts must be positive")
    if (args.requests + args.warmup_requests) % args.users:
        parser.error("timed and warm-up requests must divide evenly across the distinct-customer fixture")
    try:
        run(args)
    except LoadFailure as error:
        parser.exit(1, f"E17 load failed: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
