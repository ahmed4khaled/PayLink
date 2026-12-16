"""PayLink-owned deterministic card provider mock. Accepts synthetic test references only."""

import hashlib
import json
import os
import re
import threading
import time
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlparse


lock = threading.Lock()
charges = {}
TOKEN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
TEST_CARD = re.compile(r"test_[A-Za-z0-9._:-]{1,120}")
SCENARIOS = {"success", "declined", "invalid", "temporary-failure", "unknown", "timeout-after-charge"}


def transaction_reference(merchant_reference):
    digest = hashlib.sha256(merchant_reference.encode("utf-8")).hexdigest()[:24]
    return "card-txn-" + digest


def valid_request(value):
    try:
        amount = Decimal(value["amount"])
        return (TOKEN.fullmatch(value["merchantReference"]) is not None
                and TEST_CARD.fullmatch(value["cardReference"]) is not None
                and amount > 0 and amount.as_tuple().exponent >= -2
                and amount <= Decimal("9999999999999999.99"))
    except (KeyError, TypeError, InvalidOperation, AttributeError):
        return False


class Handler(BaseHTTPRequestHandler):
    server_version = "PayLink-Card-Mock"

    def log_message(self, _format, *_args):
        return

    def send_json(self, status, body):
        payload = json.dumps(body, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        try:
            self.wfile.write(payload)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def read_json(self):
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0 or length > 4096:
                return None
            body = json.loads(self.rfile.read(length))
            return body if isinstance(body, dict) else None
        except (ValueError, json.JSONDecodeError):
            return None

    def do_GET(self):
        path = urlparse(self.path).path
        if path == "/health":
            self.send_json(200, {"status": "UP"})
            return
        prefix = "/v1/charges/"
        if not path.startswith(prefix):
            self.send_json(404, {"reasonCode": "not-found"})
            return
        reference = unquote(path[len(prefix):])
        with lock:
            charge = charges.get(reference)
        if charge is None:
            self.send_json(404, {"reasonCode": "status-not-found"})
        else:
            self.send_json(200, charge["response"])

    def do_POST(self):
        if urlparse(self.path).path != "/v1/charges":
            self.send_json(404, {"reasonCode": "not-found"})
            return
        request = self.read_json()
        if request is None or not valid_request(request):
            self.send_json(400, {"reasonCode": "invalid-request"})
            return
        reference = request["merchantReference"]
        key = self.headers.get("Idempotency-Key")
        if key != reference:
            self.send_json(400, {"reasonCode": "invalid-idempotency-key"})
            return
        scenario = self.headers.get("X-Mock-Scenario", os.environ.get("CARD_MOCK_SCENARIO", "success"))
        if scenario not in SCENARIOS:
            self.send_json(400, {"reasonCode": "invalid-scenario"})
            return
        if scenario == "invalid":
            self.send_json(400, {"reasonCode": "invalid-request"})
            return
        if scenario == "temporary-failure":
            self.send_json(503, {"reasonCode": "temporary-provider-failure"})
            return

        intent = {"amount": request["amount"], "cardReference": request["cardReference"]}
        should_delay = False
        with lock:
            existing = charges.get(reference)
            if existing is not None:
                if existing["intent"] != intent:
                    self.send_json(409, {"reasonCode": "idempotency-conflict"})
                    return
                response = existing["response"]
            else:
                if scenario == "unknown":
                    response = {"outcome": "UNKNOWN", "reasonCode": "outcome-unknown"}
                elif scenario == "declined":
                    response = {"outcome": "DECLINED", "reasonCode": "card-declined"}
                else:
                    response = {"outcome": "CONFIRMED", "reasonCode": "approved",
                                "providerTransactionReference": transaction_reference(reference)}
                charges[reference] = {"intent": intent, "response": response}
                should_delay = scenario == "timeout-after-charge"
        if should_delay:
            time.sleep(float(os.environ.get("CARD_MOCK_TIMEOUT_DELAY_SECONDS", "8")))
        self.send_json(200 if response["outcome"] != "UNKNOWN" else 202, response)


def main():
    ThreadingHTTPServer(("0.0.0.0", int(os.environ.get("PORT", "8082"))), Handler).serve_forever()


if __name__ == "__main__":
    main()
