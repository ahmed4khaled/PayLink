"""PROPOSED PayLink-owned TopUpNet mock with signed, receipt-only test callbacks."""

import heapq
import hashlib
import hmac
import http.client
import json
import logging
import os
import sys
import threading
import time
from datetime import datetime, timezone
from http.server import ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

sys.path.append(str(Path(__file__).resolve().parents[1]))
from mock_support import MockHandler, amount, evidence, require, subscriber, token, trace

CALLBACK = "/api/v1/callbacks/topupnet"
SCENARIOS = {"success", "failed", "pending", "duplicate", "delayed", "missing",
             "conflict", "invalid-correlation", "unavailable", "malformed"}


def unique_object(pairs):
    result = dict(pairs)
    require(len(result) == len(pairs))
    return result


def destination(url, secret):
    require(len(secret) >= 32 and bool(secret.decode("utf-8").strip()))
    parsed = urlsplit(url)
    require(parsed.scheme == "http" and parsed.hostname in ("127.0.0.1", "localhost", "api")
            and parsed.port and parsed.path == CALLBACK and parsed.username is None
            and not parsed.query and not parsed.fragment)

    def deliver(payload):
        # Direct connection only. Never consult proxy settings or follow redirects.
        raw = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        timestamp = str(int(time.time()))
        delivery_id = payload["eventId"]
        canonical = b"PAYLINK-MOCK-CALLBACK-V1\n" + b"".join(
            str(len(part)).encode("ascii") + b":" + part for part in (
                timestamp.encode("ascii"), delivery_id.encode("ascii"), b"TopUpNet",
                b"POST", CALLBACK.encode("ascii"), b"application/json", raw))
        signature = hmac.new(secret, canonical, hashlib.sha256).hexdigest()
        connection = http.client.HTTPConnection(parsed.hostname, parsed.port, timeout=10)
        try:
            connection.request("POST", CALLBACK, raw, {
                "Content-Type": "application/json",
                "X-PayLink-Mock-Timestamp": timestamp,
                "X-PayLink-Mock-Delivery-Id": delivery_id,
                "X-PayLink-Mock-Signature": "v1=" + signature,
            })
            response = connection.getresponse()
            logging.info("Callback receipt HTTP %s", response.status)
            return response.status
        finally:
            connection.close()
    return deliver


class Schedule:
    """One mock clock queue. Wake early when a nearer completion is added."""
    def __init__(self):
        self.jobs = []
        self.condition = threading.Condition()
        self.stopped = False
        self.worker = threading.Thread(target=self.run, daemon=True)
        self.worker.start()

    def add(self, seconds, job):
        with self.condition:
            heapq.heappush(self.jobs, (time.monotonic() + seconds, id(job), job))
            self.condition.notify()

    def close(self):
        with self.condition:
            self.stopped = True
            self.condition.notify()

    def run(self):
        while True:
            with self.condition:
                if self.stopped:
                    return
                wait = self.jobs[0][0] - time.monotonic() if self.jobs else None
                if wait is None or wait > 0:
                    self.condition.wait(wait)
                    continue
                _, _, job = heapq.heappop(self.jobs)
            job()


def result(request, outcome):
    correlation = request["correlation"]
    ref = evidence("tn-p-", correlation, outcome, request["providerServiceCode"],
                   request["subscriberFields"], request["principal"], request["quotedEvidenceReference"])
    return dict(request, outcome=outcome, providerTransactionReference="tn-" + correlation, evidenceReference=ref)


class TopUps:
    def __init__(self, principal, delay, schedule, deliver):
        amount(principal)
        require(isinstance(delay, int) and 0 <= delay <= threading.TIMEOUT_MAX / 2)
        self.principal = principal
        self.delay = delay
        self.schedule = schedule
        self.deliver = deliver
        self.lock = threading.Lock()
        self.quotes = {}
        self.payments = {}

    def inquire(self, request, scenario):
        require(set(request) == {"providerServiceCode", "subscriberFields", "traceId"})
        require(scenario in ("success", "refused", "unavailable", "malformed"))
        service = token(request["providerServiceCode"])
        fields = subscriber(request["subscriberFields"])
        correlation = trace(request["traceId"])
        if scenario == "unavailable":
            return 503, {"error": "unavailable"}
        if scenario == "malformed":
            return 200, b"{"
        refused = scenario == "refused"
        outcome = "refused" if refused else "quoted"
        ref = evidence("tn-q-", correlation, outcome, service, fields, "" if refused else self.principal)
        body = dict(request, outcome=outcome, evidenceReference=ref)
        if not refused:
            body.update(principal=self.principal, currency="EGP")
            with self.lock:
                self.quotes[ref] = (service, fields, amount(self.principal))
        return 200, body

    def submit(self, request, scenario):
        require(scenario in SCENARIOS)
        require(set(request) == {"providerServiceCode", "subscriberFields", "correlation",
                                 "principal", "currency", "quotedEvidenceReference"})
        require(request["currency"] == "EGP")
        correlation = token(request["correlation"])
        quote = token(request["quotedEvidenceReference"], 128)
        data = (token(request["providerServiceCode"]), subscriber(request["subscriberFields"]),
                amount(request["principal"]))
        with self.lock:
            existing = self.payments.get(correlation)
            if existing:
                if existing["intent"] != (data, quote):
                    return 409, {"error": "correlation-reused"}
                return 202, existing["accepted"]
            require(self.quotes.get(quote) == data)
            accepted = result(request, "accepted")
            self.payments[correlation] = {"intent": (data, quote), "accepted": accepted,
                                          "current": result(request, "pending"), "submitted": time.time_ns()}
        if scenario != "pending":
            delay = self.delay * (2 if scenario == "delayed" else 1)
            self.schedule(delay, lambda: self.finish(request, scenario))
        if scenario == "unavailable":
            return 503, {"error": "unavailable"}
        if scenario == "malformed":
            return 202, b"{"
        return 202, accepted

    def finish(self, request, scenario):
        correlation = request["correlation"]
        final = result(request, "failed" if scenario == "failed" else "success")
        occurred = datetime.now(timezone.utc).isoformat(timespec="microseconds").replace("+00:00", "Z")
        with self.lock:
            payment = self.payments[correlation]
            if payment["current"]["outcome"] != "pending":
                return
            payment.update(current=final, occurred=occurred)
        if scenario == "missing":
            return
        payload = {key: final[key] for key in ("correlation", "outcome", "providerTransactionReference",
                                               "evidenceReference")}
        payload.update(eventId="tn-event-" + correlation, occurredAt=occurred)
        deliveries = [payload]
        if scenario == "duplicate":
            deliveries.append(payload)
        if scenario == "conflict":
            deliveries.append(dict(payload, outcome="failed",
                                   evidenceReference=result(request, "failed")["evidenceReference"]))
        if scenario == "invalid-correlation":
            payload["correlation"] = "invalid" if correlation != "invalid" else "other"
        for delivery in deliveries:
            try:
                self.deliver(delivery)
            except (OSError, http.client.HTTPException):
                logging.warning("Callback transport failed")

    def status(self, correlation):
        with self.lock:
            payment = self.payments.get(correlation)
            if payment:
                return 200, payment["current"]
        return 404, {"error": "status-not-found"}


class ProviderServer(ThreadingHTTPServer):
    # Hold connection bursts in the kernel instead of dropping them before the mock can accept.
    request_queue_size = 256


class Handler(MockHandler):
    def do_GET(self):
        if self.path == "/health":
            return self.respond(200, {"status": "UP"})
        try:
            require(self.path.startswith("/v1/payments/"))
            reply = self.server.topups.status(token(self.path.removeprefix("/v1/payments/")))
        except ValueError:
            reply = 400, {"error": "invalid-request"}
        self.respond(*reply)

    def do_POST(self):
        try:
            request = json.loads(self.body("application/json"), object_pairs_hook=unique_object)
            require(isinstance(request, dict))
            default = self.server.payment_scenario if self.path == "/v1/payments" else "success"
            scenario = self.headers.get("X-Mock-Scenario", default)
            if self.path == "/v1/inquiries":
                reply = self.server.topups.inquire(request, scenario)
            elif self.path == "/v1/payments":
                reply = self.server.topups.submit(request, scenario)
            else:
                reply = 404, {"error": "not-found"}
        except (ValueError, RecursionError):
            reply = 400, {"error": "invalid-request"}
        self.respond(*reply)


def create_server(address, topups, payment_scenario="success"):
    require(payment_scenario in ("success", "failed"))
    server = ProviderServer(address, Handler)
    server.topups = topups
    server.payment_scenario = payment_scenario
    return server


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    callback = destination(os.environ.get("TOPUPNET_CALLBACK_URL", "http://127.0.0.1:8080" + CALLBACK),
                           os.environ.get("TOPUPNET_MOCK_CALLBACK_SECRET", "").encode("utf-8"))
    scheduler = Schedule()
    state = TopUps(os.environ.get("TOPUPNET_MOCK_PRINCIPAL", "100.00"),
                   int(os.environ.get("TOPUPNET_CALLBACK_DELAY_SECONDS", "120")), scheduler.add,
                   callback)
    create_server(("0.0.0.0", 8083), state,
                  os.environ.get("TOPUPNET_MOCK_PAYMENT_SCENARIO", "success")).serve_forever()
