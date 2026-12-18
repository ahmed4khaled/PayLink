"""Local two-command demonstration. Only generated identities and private Compose services."""
import argparse
import json
import os
import secrets
import subprocess
import sys
import time
import uuid
from decimal import Decimal
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
API = "http://127.0.0.1:27980/api/v1/"
START = time.monotonic()


def trace(*parts):
    print(f"[{time.monotonic() - START:6.1f}s]", *parts, flush=True)


def check(ok, description):
    if not ok:
        raise RuntimeError(description)


def compose(*args, sql=None):
    command = ["docker", "compose", *args]
    if sql is not None:
        return subprocess.check_output(command, text=True, input=sql).strip()
    subprocess.run(command, check=True)


def query(sql):
    return compose("exec", "-T", "db", "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                   "-U", "demo", "-d", "demo", sql=sql)


def show_payments():
    token = None

    def api(route, body=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        data = json.dumps(body).encode() if body is not None else None
        with urlopen(Request(API + route, data=data, headers=headers), timeout=20) as reply:
            return json.load(reply)

    def balance():
        wallet = api("wallet/balance")
        values = tuple(Decimal(wallet[key]["amount"]) for key in ("available", "held"))
        trace("GET wallet/balance    available", values[0], "   held", values[1], "EGP")
        return values

    credentials = dict(phoneNumber=f"010{secrets.randbelow(100000000):08d}", password=secrets.token_urlsafe(24))
    api("accounts", dict(credentials, fullName="Demo Customer"))
    token = api("auth/login", credentials)["accessToken"]
    trace("POST accounts + auth/login    authenticated BASIC customer")
    result = api("wallet/card-top-ups", dict(amount="1000.00", idempotencyKey=str(uuid.uuid4()),
                                             syntheticCardReference="test_compose"))
    check(result["status"] == "CONFIRMED", "Unconfirmed card funding")
    trace("POST wallet/card-top-ups    mock card confirmed")
    check(balance() == (1000, 0), "Funding balance")
    for biller, terminal in [("ElectroCo", "COMPLETED"), ("TopUpNet", "REFUNDED")]:
        service = uuid.uuid4()
        query(f"""BEGIN;
            INSERT INTO billers(biller_id,code,display_name) VALUES ('{uuid.uuid4()}','{biller}','Demo')
                ON CONFLICT(code) DO NOTHING;
            INSERT INTO biller_services(service_id,biller_id,provider_service_code,display_name)
                SELECT '{service}',biller_id,'demo-{service}','Bill' FROM billers WHERE code='{biller}';
            INSERT INTO service_input_fields(service_id,field_name,required,max_length)
                VALUES ('{service}','meterNumber',true,32);
            INSERT INTO fee_rules(fee_rule_id,service_id,kind,fixed_fee)
                VALUES ('{uuid.uuid4()}','{service}','FIXED',2.50);
            COMMIT;""")
        quote = api("payments/inquiries", dict(serviceId=str(service), subscriberFields={"meterNumber": "0012345678"}))
        total = Decimal(quote["total"]["amount"])
        check(total == Decimal("102.50"), "Unexpected quote")
        trace("POST payments/inquiries   ", biller, " 100.00 + 2.50 =", total, "EGP")
        request = dict(quoteId=quote["quoteId"], idempotencyKey=str(uuid.uuid4()))
        initial = api("payments", request)
        ref = initial["reference"]
        trace("POST payments   ", ref, initial["state"])
        payment_id = uuid.UUID(ref.removeprefix("PAY-"))
        replay = api("payments", request)
        check(replay["reference"] == ref, "Replay mismatch")
        trace("Replay returns the original reference")
        if biller == "TopUpNet":
            available, held = balance()
            if initial["state"] == "SENT_TO_BILLER" and held:
                check((available, held) == (1000 - 2 * total, total), "Expected reservation")
            trace("Waiting for signed failure callback")
        deadline = time.monotonic() + 160
        while time.monotonic() < deadline:
            state = api("payments/" + ref)["state"]
            if state == terminal:
                break
            check(state in ("SENT_TO_BILLER", "FAILED"), f"Unexpected payment state {state}")
            time.sleep(.5)
        check(state == terminal, "Payment did not reach " + terminal)
        history = query(f"""SELECT string_agg(to_status,' -> ' ORDER BY sequence_no)
                        FROM payment_status_history WHERE payment_id='{payment_id}'""")
        trace("PostgreSQL   ", history)
        if biller == "TopUpNet":
            check("FAILED -> REFUNDED" in history, "Missing failed payment release")
        effects = query(f"""SELECT string_agg(kind,',' ORDER BY kind) FROM financial_movements
                           WHERE payment_id='{payment_id}' AND finalized""")
        trace("Finalized movements   ", effects)
        check(effects == ("CAPTURE,HOLD" if biller == "ElectroCo" else "HOLD,RELEASE"), "Movement mismatch")
        check(balance() == (1000 - total, 0), "Payment balance")
        for _ in range(100):
            sent = query(f"""SELECT count(*) FROM notification_deliveries d JOIN work_outbox w USING(event_id)
                         WHERE d.payment_id='{payment_id}' AND w.consumed_at IS NOT NULL AND delivery_state='SENT'""")
            if sent == "2":
                break
            time.sleep(.2)
        check(sent == "2", "Missing dispatch")
        trace("RabbitMQ event consumed   2 mock notifications sent")
    trace("Verified one charge, one full release and no residual hold")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="run CI smoke checks with a two-second callback, then exit")
    args = parser.parse_args()
    os.chdir(ROOT)
    jar = "target/paylink-0.0.1-SNAPSHOT.jar"
    check(Path(jar).is_file(), "Build first with the Maven wrapper")
    project = "paylink-demo-" + secrets.token_hex(5)
    files = ["docker-compose.yml", "docker-compose.mocks.yml", "docker-compose.broker.yml",
             "scripts/docker-compose.demo.yml"]
    os.environ.update(COMPOSE_PROJECT_NAME=project, COMPOSE_FILE=os.pathsep.join(files),
                      COMPOSE_PATH_SEPARATOR=os.pathsep, POSTGRES_DB="demo", POSTGRES_USER="demo",
                      POSTGRES_PASSWORD=secrets.token_hex(24), TOPUPNET_MOCK_CALLBACK_SECRET=secrets.token_hex(32),
                      PAYLINK_BROKER_PASSWORD=secrets.token_hex(32), PAYLINK_API_PORT="27980",
                      MANAGEMENT_ENDPOINT_HEALTH_SHOW_DETAILS="always" if args.check else "never",
                      MANAGEMENT_ENDPOINT_HEALTH_SHOW_COMPONENTS="always" if args.check else "never",
                      ELECTROCO_VERSION="v1", DEMO_RESULT="success" if args.check else "failed",
                      TOPUPNET_CALLBACK_DELAY_SECONDS="2" if args.check else "120")
    for name in ("PAYLINK_API", "AQUACO_MOCK", "ELECTROCO_MOCK", "TOPUPNET_MOCK", "CARD_PROVIDER_MOCK"):
        os.environ[name + "_IMAGE"] = "paylink-demo-" + name.lower().replace("_", "-") + ":local"
    trace("Starting isolated Compose project", project)
    try:
        compose("up", "-d", "--build", "--wait", "--wait-timeout", "240")
        trace("Healthy services including API, PostgreSQL, RabbitMQ and four mocks")
        if args.check:
            for task in (["flyway_migration_guard.py", "--jar", jar], ["provider_smoke.py"],
                         ["unified_payment_smoke.py"], ["docker_smoke.py", "--api-base-url", API.split("/api")[0],
                          "--provider-base-url", "http://127.0.0.1:27981",
                          "--card-provider-base-url", "http://127.0.0.1:27982", "--timeout", "60", "--request-timeout", "5"]):
                subprocess.run([sys.executable, "scripts/ci/" + task[0], *task[1:]], check=True)
            os.environ["DEMO_RESULT"] = "failed"
            compose("up", "-d", "--no-deps", "--wait", "topupnet-mock")
        show_payments()
        if not args.check and sys.stdin.isatty():
            input("Press Enter to stop and remove this disposable demo. ")
    finally:
        trace("Cleaning up", project)
        compose("down", "--volumes")


if __name__ == "__main__":
    main()
