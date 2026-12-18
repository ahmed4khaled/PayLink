"""Exercise the assembled mock stack in a disposable Compose project."""
import json
import os
import secrets
import subprocess
import time
import uuid
from decimal import Decimal
from urllib.request import Request, urlopen


def run():
    api = "http://127.0.0.1:" + os.getenv("PAYLINK_API_PORT", "8080") + "/api/v1/"
    token = None

    def call(path, body=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        data = json.dumps(body).encode() if body is not None else None
        with urlopen(Request(api + path, data=data, headers=headers), timeout=20) as response:
            return json.load(response)

    def sql(statement):
        args = ["docker", "compose", "exec", "-T", "db", "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                "-U", os.environ["POSTGRES_USER"], "-d", os.environ["POSTGRES_DB"]]
        return subprocess.check_output(args, input=statement.encode()).decode().strip()

    phone = "010" + "".join(secrets.choice("0123456789") for _ in range(8))
    credentials = {"phoneNumber": phone, "password": secrets.token_urlsafe(24)}
    call("accounts", {"fullName": "Smoke Customer", **credentials})
    token = call("auth/login", credentials)["accessToken"]
    funded = call("wallet/card-top-ups", {"amount": "1000.00", "idempotencyKey": str(uuid.uuid4()),
                                         "syntheticCardReference": "test_compose"})
    assert funded["status"] == "CONFIRMED", funded["status"]
    expected = Decimal("1000.00")
    for provider in ("ElectroCo", "AquaCo", "TopUpNet"):
        # Seed only generated Catalog fixtures. All financial actions use authenticated production routes.
        service = str(uuid.uuid4())
        sql(f"""BEGIN;
            INSERT INTO billers(biller_id,code,display_name) VALUES ('{uuid.uuid4()}','{provider}','Smoke')
                ON CONFLICT(code) DO NOTHING;
            INSERT INTO biller_services(service_id,biller_id,provider_service_code,display_name)
                SELECT '{service}',biller_id,'smoke-{service}','Smoke' FROM billers WHERE code='{provider}';
            INSERT INTO service_input_fields(service_id,field_name,required,max_length)
                VALUES ('{service}','meterNumber',true,32);
            INSERT INTO fee_rules(fee_rule_id,service_id,kind,fixed_fee)
                VALUES ('{uuid.uuid4()}','{service}','FIXED',2.50);
            COMMIT;""")
        quote = call("payments/inquiries", {"serviceId": service, "subscriberFields": {"meterNumber": "0012345678"}})
        request = {"quoteId": quote["quoteId"], "idempotencyKey": str(uuid.uuid4())}
        payment = call("payments", request)
        ref = payment["reference"]
        assert call("payments", request)["reference"] == ref
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            state = call("payments/" + ref)["state"]
            if state == "COMPLETED":
                break
            assert state == "SENT_TO_BILLER", state
            time.sleep(.2)
        assert state == "COMPLETED", state
        expected -= Decimal(quote["total"]["amount"])
        balance = call("wallet/balance")
        assert Decimal(balance["available"]["amount"]) == expected and Decimal(balance["held"]["amount"]) == 0
        if provider == "TopUpNet":
            payment_id = uuid.UUID(ref.removeprefix("PAY-"))
            assert sql(f"SELECT count(*) FROM biller_callback_receipts WHERE provider_correlation='PAY-{payment_id}'") == "1"
        print("PASS", provider, "authenticated inquiry, payment, replay, completion and exact wallet balance")


if __name__ == "__main__":
    run()
