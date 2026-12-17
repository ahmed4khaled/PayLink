"""PayLink-owned deterministic ElectroCo V1 HTTP mock; not an ElectroCo product API."""

import hmac
import json
import os
import re
import threading
import time
import uuid
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlparse


lock = threading.Lock()
evidence_records = {}
payments = {}
callback_receipts = {}
TOKEN = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]*")


def valid_token(value, maximum):
    return isinstance(value, str) and len(value) <= maximum and TOKEN.fullmatch(value) is not None


def make_evidence_record(operation, correlation, result, operation_data):
    reference = "ev-" + uuid.uuid4().hex
    return {
        "reference": reference,
        "operation": operation,
        "correlation": correlation,
        "result": result,
        "operationData": operation_data,
    }


def evidence(operation, correlation, result, operation_data):
    record = make_evidence_record(operation, correlation, result, operation_data)
    with lock:
        evidence_records[record["reference"]] = record
    return record


class Handler(BaseHTTPRequestHandler):
    server_version = "PayLink-ElectroCo-V1-Mock"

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
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > 16384:
            raise ValueError("invalid body size")
        value = json.loads(self.rfile.read(length))
        if not isinstance(value, dict):
            raise ValueError("JSON object required")
        return value

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/health":
            self.send_json(200, {"status": "UP"})
            return
        prefix = "/v1/payments/"
        if not parsed.path.startswith(prefix):
            self.send_json(404, {"reasonCode": "not-found"})
            return
        correlation = unquote(parsed.path[len(prefix):])
        with lock:
            result = payments.get(correlation)
        if result is None:
            self.send_json(404, {"reasonCode": "status-not-found"})
            return
        self.send_json(200, result)

    def do_POST(self):
        try:
            request = self.read_json()
            scenario = self.headers.get("X-Mock-Scenario", "success")
            if self.path == "/v1/inquiries":
                self.inquiry(request, scenario)
            elif self.path == "/v1/payments":
                self.submit(request, scenario)
            elif self.path == "/v1/callbacks/electroco":
                self.callback(request)
            else:
                self.send_json(404, {"reasonCode": "not-found"})
        except (ValueError, KeyError, TypeError, json.JSONDecodeError):
            self.send_json(400, {"reasonCode": "invalid-request"})

    def inquiry(self, request, scenario):
        service = request["providerServiceCode"]
        meter = request["meterNumber"]
        trace = request["traceId"]
        if not valid_token(service, 64) or not meter or not valid_token(trace, 64):
            self.send_json(400, {"reasonCode": "invalid-request"})
            return
        if scenario == "unavailable":
            self.send_json(503, {"reasonCode": "provider-unavailable"})
            return
        if scenario not in ("success", "refused", "pending", "uncertain", "delay-12s"):
            self.send_json(400, {"reasonCode": "unknown-scenario"})
            return
        outcome = "REFUSED" if scenario == "refused" else "QUOTED"
        principal = "100.00"
        data = {"providerServiceCode": service, "meterNumber": meter}
        response = {"outcome": outcome, "reasonCode": "meter-not-found" if outcome == "REFUSED" else "quoted"}
        if outcome == "QUOTED":
            response["principal"] = principal
            data["principal"] = principal
        response["evidence"] = evidence("INQUIRY", trace, outcome, data)
        self.send_json(200, response)

    def submit(self, request, scenario):
        correlation = request["correlation"]
        service = request["providerServiceCode"]
        meter = request["meterNumber"]
        principal = request["principal"]
        quoted_reference = request["quotedEvidenceReference"]
        try:
            amount = Decimal(principal)
            if (amount <= 0 or amount.as_tuple().exponent < -2
                    or amount > Decimal("9999999999999999.99")):
                raise ValueError("invalid amount")
        except (ValueError, AttributeError, InvalidOperation):
            self.send_json(400, {"reasonCode": "invalid-principal"})
            return
        operation_data = {
            "providerServiceCode": service,
            "meterNumber": meter,
            "principal": principal,
            "quotedEvidenceReference": quoted_reference,
        }
        if not valid_token(correlation, 64) or not valid_token(service, 64) or not meter:
            self.send_json(400, {"reasonCode": "invalid-request"})
            return
        response_status = 200
        response_body = None
        delay_response = False
        with lock:
            quote = evidence_records.get(quoted_reference)
            if quote is None or quote["operation"] != "INQUIRY" or quote["result"] != "QUOTED":
                response_status = 400
                response_body = {"reasonCode": "invalid-quoted-evidence"}
            else:
                quote_data = quote["operationData"]
                if (quote_data.get("providerServiceCode") != service or quote_data.get("meterNumber") != meter
                        or Decimal(quote_data.get("principal", "0")) != amount):
                    response_status = 400
                    response_body = {"reasonCode": "quoted-evidence-mismatch"}
                else:
                    existing = payments.get(correlation)
                    if existing is not None:
                        if existing["operationData"] != operation_data:
                            response_status = 409
                            response_body = {"reasonCode": "correlation-reused"}
                        else:
                            response_body = existing
                    elif scenario not in (
                            "success", "refused", "pending", "uncertain", "unavailable", "delay-12s"):
                        response_status = 400
                        response_body = {"reasonCode": "unknown-scenario"}
                    else:
                        outcome = {
                            "success": "CONFIRMED",
                            "refused": "DEFINITIVELY_FAILED",
                            "pending": "PENDING",
                            "uncertain": "UNCERTAIN",
                            "unavailable": "CONFIRMED",
                            "delay-12s": "CONFIRMED",
                        }[scenario]
                        response = {
                            "outcome": outcome,
                            "correlation": correlation,
                            "reasonCode": outcome.lower().replace("_", "-"),
                            "operationData": operation_data,
                        }
                        if outcome in ("CONFIRMED", "DEFINITIVELY_FAILED", "PENDING"):
                            record = make_evidence_record("PAYMENT", correlation, outcome, operation_data)
                            evidence_records[record["reference"]] = record
                            response["evidence"] = record
                        if outcome == "CONFIRMED":
                            response["receiptReference"] = "receipt-" + uuid.uuid4().hex
                        payments[correlation] = response
                        if scenario == "unavailable":
                            response_status = 503
                            response_body = {"reasonCode": "response-unavailable"}
                        else:
                            response_body = response
                            delay_response = scenario == "delay-12s"
        if delay_response:
            time.sleep(12)
        self.send_json(response_status, response_body)

    def callback(self, request):
        correlation = request.get("correlation")
        event_id = request.get("eventId")
        transaction_reference = request.get("providerTransactionReference")
        outcome = request.get("outcome")
        reason_code = request.get("reasonCode")
        occurred_at = request.get("occurredAt")
        evidence = request.get("evidence")
        if (not valid_token(correlation, 64) or not valid_token(event_id, 128)
                or outcome not in ("CONFIRMED", "DEFINITIVELY_FAILED", "PENDING", "UNCERTAIN")
                or not valid_token(reason_code, 64)):
            self.send_json(400, {"reasonCode": "invalid-callback"})
            return
        if outcome in ("CONFIRMED", "DEFINITIVELY_FAILED") and not evidence:
            self.send_json(400, {"reasonCode": "evidence-required"})
            return
        with lock:
            if correlation not in payments:
                self.send_json(404, {"reasonCode": "unknown-correlation"})
                return
            fingerprint_payload = {
                "provider": "ElectroCo",
                "correlation": correlation,
                "eventId": event_id,
                "providerTransactionReference": transaction_reference,
                "outcome": outcome,
                "reasonCode": reason_code,
                "occurredAt": occurred_at,
                "evidence": evidence,
            }
            fingerprint = json.dumps(fingerprint_payload, sort_keys=True, separators=(",", ":"))
            existing = callback_receipts.get(event_id)
            if existing is not None:
                if existing == fingerprint:
                    self.send_json(200, {"disposition": "DUPLICATE"})
                else:
                    self.send_json(409, {"reasonCode": "conflicting-callback"})
                return
            callback_receipts[event_id] = fingerprint
        self.send_json(200, {"disposition": "ACCEPTED"})


def v2_fields(data, outbound):
    result = {}
    for name, value in data.items():
        if outbound and name == "principal":
            result["amountPiastres"] = int(Decimal(value) * 100)
        elif not outbound and name == "amountPiastres":
            if type(value) is not int or not 0 < value < 10 ** 18:
                raise ValueError("invalid piastres")
            result["principal"] = format(Decimal(value).scaleb(-2), ".2f")
        else:
            names = ({"correlation": "transactionId", "meterNumber": "meterId"} if outbound else
                     {"transactionId": "correlation", "meterId": "meterNumber"})
            if not outbound and name in ("principal", "correlation", "meterNumber"):
                raise ValueError("invalid V2 field")
            result[names.get(name, name)] = v2_fields(value, outbound) if isinstance(value, dict) else value
    return result


class V2Handler(Handler):
    def send_json(self, status, body):
        super().send_json(status, v2_fields(body, True))

    def do_GET(self):
        self.send_json(200, {"status": "UP"}) if self.path == "/health" else self.send_json(404, {})

    def do_POST(self):
        if self.path != "/v2/operations":
            self.send_json(404, {})
            return
        try:
            size = int(self.headers.get("Content-Length", 0))
            if not 0 < size <= 16384:
                raise ValueError("size")
            body = self.rfile.read(size)
            expected = hmac.digest(self.server.signing_key, body, "sha256").hex()
            signatures = self.headers.get_all("X-ElectroCo-Mock-Signature") or []
            if len(signatures) != 1 or not hmac.compare_digest(signatures[0], expected):
                self.send_json(401, {})
                return
            envelope = json.loads(body)
            data = v2_fields(envelope["data"], False)
            operation = envelope["operation"]
            if operation == "inquiry":
                self.inquiry(data, "success")
            elif operation == "payment":
                self.submit(data, "success")
            elif operation == "status":
                with lock:
                    result = payments.get(data["correlation"])
                self.send_json(200 if result else 404, result or {})
            else:
                raise ValueError("operation")
        except (ValueError, KeyError, TypeError, AttributeError):
            self.send_json(400, {})


if __name__ == "__main__":
    v2 = os.environ.get("ELECTROCO_MOCK_VERSION") == "2"
    server = ThreadingHTTPServer(("0.0.0.0", int(os.environ.get("PORT", "8081"))), V2Handler if v2 else Handler)
    if v2:
        server.signing_key = os.environ["ELECTROCO_V2_SECRET"].encode()
        if len(server.signing_key) < 32:
            raise ValueError("V2 mock secret too short")
    server.serve_forever()
