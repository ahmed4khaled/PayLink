"""Smoke-check only the runtime endpoints implemented by PayLink today."""

import argparse
import json
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.request import urlopen


class SmokeCheckError(RuntimeError):
    """A runtime smoke assertion failed."""


def get_json(url: str, request_timeout: float) -> dict:
    try:
        with urlopen(url, timeout=request_timeout) as response:
            if response.status != 200:
                raise SmokeCheckError(f"{url}: expected HTTP 200, received {response.status}")
            payload = response.read()
    except HTTPError as error:
        raise SmokeCheckError(f"{url}: expected HTTP 200, received {error.code}") from error
    except (URLError, TimeoutError, OSError) as error:
        raise SmokeCheckError(f"{url}: request failed: {error}") from error
    try:
        value = json.loads(payload)
    except (UnicodeDecodeError, json.JSONDecodeError) as error:
        raise SmokeCheckError(f"{url}: response was not valid JSON: {error}") from error
    if not isinstance(value, dict):
        raise SmokeCheckError(f"{url}: expected a JSON object")
    return value


def assert_healthy(body: dict, service: str, require_database: bool = False) -> None:
    if body.get("status") != "UP":
        raise SmokeCheckError(f"{service}: expected status UP, received {body.get('status')!r}")
    if require_database:
        database = body.get("components", {}).get("db", {})
        if database.get("status") != "UP":
            raise SmokeCheckError(
                f"{service}: expected PostgreSQL health UP, received {database.get('status')!r}"
            )


def wait_for_health(
    url: str,
    service: str,
    timeout: float,
    request_timeout: float,
    require_database: bool = False,
    interval: float = 2.0,
) -> dict:
    deadline = time.monotonic() + timeout
    last_error = "no response"
    while True:
        try:
            body = get_json(url, request_timeout)
            assert_healthy(body, service, require_database)
            return body
        except SmokeCheckError as error:
            last_error = str(error)
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise SmokeCheckError(
                f"{service} did not become healthy within {timeout:g}s; last result: {last_error}"
            )
        time.sleep(min(interval, remaining))


def run_smoke(api_base_url: str, provider_base_url: str, timeout: float, request_timeout: float,
              card_provider_base_url: str | None = None,
              require_database_health: bool = True) -> None:
    wait_for_health(
        f"{api_base_url}/actuator/health", "PayLink application", timeout, request_timeout,
        require_database=require_database_health,
    )
    health_scope = "application and PostgreSQL" if require_database_health else "application"
    print(f"PASS: Actuator reports {health_scope} health UP", flush=True)

    api_description = get_json(f"{api_base_url}/v3/api-docs", request_timeout)
    if not isinstance(api_description.get("openapi"), str) or not isinstance(api_description.get("paths"), dict):
        raise SmokeCheckError("/v3/api-docs: expected OpenAPI version and paths fields")
    print("PASS: generated OpenAPI endpoint returns version and paths", flush=True)

    wait_for_health(f"{provider_base_url}/health", "ElectroCo V1 mock", timeout, request_timeout)
    print("PASS: ElectroCo V1 mock health UP", flush=True)
    if card_provider_base_url:
        wait_for_health(f"{card_provider_base_url}/health", "Card provider mock", timeout, request_timeout)
        print("PASS: Card provider mock health UP", flush=True)
    print(
        "LIMITATION: this deployment smoke verifies health and generated OpenAPI only; "
        "it does not exercise authenticated business flows, provider calls, or bill payment.",
        flush=True,
    )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-base-url", required=True)
    parser.add_argument("--provider-base-url", required=True)
    parser.add_argument("--card-provider-base-url")
    parser.add_argument("--timeout", type=float, default=60.0)
    parser.add_argument("--request-timeout", type=float, default=5.0)
    parser.add_argument(
        "--database-health-checked-separately", action="store_true",
        help="Do not require Actuator to expose database component details; deployment checks PostgreSQL separately.",
    )
    args = parser.parse_args()
    if args.timeout <= 0 or args.request_timeout <= 0:
        parser.error("timeouts must be positive")
    try:
        run_smoke(args.api_base_url.rstrip("/"), args.provider_base_url.rstrip("/"),
                  args.timeout, args.request_timeout,
                  card_provider_base_url=(args.card_provider_base_url.rstrip("/")
                                          if args.card_provider_base_url else None),
                  require_database_health=not args.database_health_checked_separately)
    except SmokeCheckError as error:
        print(f"SMOKE FAILURE: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
