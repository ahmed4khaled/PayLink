"""Deterministic HTTP and callback tests for the PROPOSED mobile mock."""

import hashlib
import hmac
import json
import secrets
import threading
import unittest
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server import CALLBACK, Schedule, TopUps, create_server, destination

INQUIRY = {"traceId": "00000000-0000-0000-0000-000000000001",
           "providerServiceCode": "mobile", "subscriberFields": {"account": "01234"}}


class TopUpNetTests(unittest.TestCase):
    def test_pending_connection_capacity_for_quote_bursts(self):
        self.assertGreaterEqual(type(self.httpd).request_queue_size, 144)

    @classmethod
    def setUpClass(cls):
        cls.httpd = create_server(("127.0.0.1", 0), None)
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        cls.url = "http://127.0.0.1:" + str(cls.httpd.server_port)

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        cls.thread.join()

    def setUp(self):
        self.secret = secrets.token_hex(32).encode()
        self.jobs = []
        self.sent = []
        self.state = TopUps("100.01", 120, lambda seconds, fn: self.jobs.append((seconds, fn)), self.deliver)
        self.httpd.topups = self.state

    def deliver(self, payload):
        self.assertFalse(self.state.lock.locked())
        self.sent.append(payload)

    def call(self, path, body=None, scenario="success"):
        if isinstance(body, dict):
            body = json.dumps(body).encode()
        req = Request(self.url + path, data=body, headers={
            "Content-Type": "application/json", "X-Mock-Scenario": scenario})
        try:
            with urlopen(req, timeout=5) as reply:
                return reply.status, json.loads(reply.read())
        except HTTPError as error:
            with error:
                return error.code, json.loads(error.read())

    def payment(self, correlation="p-1"):
        status, quote = self.call("/v1/inquiries", INQUIRY)
        self.assertEqual(200, status)
        self.assertEqual("quoted", quote["outcome"])
        self.assertEqual("100.01", quote["principal"])
        return {"correlation": correlation, "providerServiceCode": INQUIRY["providerServiceCode"],
                "subscriberFields": INQUIRY["subscriberFields"], "currency": "EGP",
                "principal": quote["principal"], "quotedEvidenceReference": quote["evidenceReference"]}

    def test_demo_rejection_uses_regular_payment_request_and_callback(self):
        request = self.payment()
        self.httpd.payment_scenario = "failed"
        self.addCleanup(setattr, self.httpd, "payment_scenario", "success")
        req = Request(self.url + "/v1/payments", data=json.dumps(request).encode(),
                      headers={"Content-Type": "application/json"})
        with urlopen(req, timeout=5) as reply:
            self.assertEqual(202, reply.status)
        self.assertEqual(120, self.jobs[0][0])
        self.jobs[0][1]()
        self.assertEqual("failed", self.sent[0]["outcome"])
        self.assertEqual("failed", self.call("/v1/payments/p-1")[1]["outcome"])

    def test_health_refused_and_outage(self):
        self.assertEqual((200, {"status": "UP"}), self.call("/health"))
        refused = self.call("/v1/inquiries", INQUIRY, "refused")[1]
        self.assertEqual("refused", refused["outcome"])
        self.assertNotIn("principal", refused)
        self.assertEqual(503, self.call("/v1/inquiries", INQUIRY, "unavailable")[0])
        self.assertEqual(404, self.call("/v1/payments/unknown")[0])

    def test_acceptance_delayed_success_and_repeated_status(self):
        request = self.payment()
        accepted = self.call("/v1/payments", request, "delayed")
        self.assertEqual(202, accepted[0])
        self.assertEqual("accepted", accepted[1]["outcome"])
        self.assertEqual("pending", self.call("/v1/payments/p-1")[1]["outcome"])
        self.assertFalse(self.sent)
        self.assertEqual(240, self.jobs[0][0])
        self.jobs[0][1]()
        final = self.call("/v1/payments/p-1")
        self.assertEqual(final, self.call("/v1/payments/p-1"))
        self.assertEqual("success", final[1]["outcome"])
        self.assertEqual(accepted, self.call("/v1/payments", request, "failed"))
        self.assertEqual(1, len(self.jobs))
        self.assertEqual(1, len(self.sent))
        for key in ("correlation", "providerTransactionReference", "outcome", "evidenceReference"):
            self.assertEqual(final[1][key], self.sent[0][key])
        self.assertNotIn("subscriberFields", self.sent[0])

    def test_failure_pending_and_missing_callback(self):
        self.call("/v1/payments", self.payment("pending"), "pending")
        self.assertFalse(self.jobs)
        for scenario, outcome in (("failed", "failed"), ("missing", "success")):
            self.call("/v1/payments", self.payment(scenario), scenario)
            self.jobs[-1][1]()
            self.assertEqual(outcome, self.call("/v1/payments/" + scenario)[1]["outcome"])
        self.assertEqual(["failed"], [payload["outcome"] for payload in self.sent])
        self.assertEqual("pending", self.call("/v1/payments/pending")[1]["outcome"])

    def test_duplicate_conflict_and_invalid_correlation_preserve_original_status(self):
        for scenario in ("duplicate", "conflict", "invalid-correlation"):
            self.call("/v1/payments", self.payment(scenario), scenario)
            self.jobs[-1][1]()
            self.assertEqual("success", self.call("/v1/payments/" + scenario)[1]["outcome"])
        self.assertEqual(5, len(self.sent))
        self.assertEqual(self.sent[0], self.sent[1])
        self.assertEqual(self.sent[2]["eventId"], self.sent[3]["eventId"])
        self.assertNotEqual(self.sent[2]["outcome"], self.sent[3]["outcome"])
        self.assertNotEqual("invalid-correlation", self.sent[4]["correlation"])

    def test_concurrent_submissions_schedule_once_and_conflicts_fail(self):
        req = self.payment()
        with ThreadPoolExecutor(max_workers=4) as pool:
            replies = list(pool.map(lambda _: self.call("/v1/payments", req), range(8)))
        self.assertTrue(all(reply == replies[0] for reply in replies))
        self.assertEqual(202, replies[0][0])
        self.assertEqual(1, len(self.jobs))
        self.assertEqual(409, self.call("/v1/payments", dict(req, principal="100.02"))[0])

    def test_invalid_shape_money_and_destination_injection(self):
        req = self.payment()
        for change in ({"callbackUrl": "http://example.invalid"}, {"principal": 100.01},
                       {"principal": "100.011"}, {"currency": "USD"}, {"principal": "100.02"},
                       {"correlation": "../p"}, {"quotedEvidenceReference": "wrong"}, {"subscriberFields": {}}):
            self.assertEqual(400, self.call("/v1/payments", dict(req, **change))[0])
        for invalid in (b'{"a":1,"a":2}', b'{', b'[]', b'{"subscriberFields":null}'):
            self.assertEqual(400, self.call("/v1/inquiries", invalid)[0])
        self.assertFalse(self.jobs)
        for invalid in ("http://example.org:8080" + CALLBACK, "http://api:8080/other",
                        "http://api:8080" + CALLBACK + "?other", "http://u@api:8080" + CALLBACK):
            with self.assertRaises(ValueError):
                destination(invalid, self.secret)

    def test_callback_signer_requires_private_configuration(self):
        for secret in (b"", b"short", b" " * 32):
            with self.assertRaises(ValueError):
                destination("http://api:8080" + CALLBACK, secret)

    def test_ambiguous_http_and_delivery_failure_preserve_status(self):
        def fail(_payload):
            raise OSError()
        self.state.deliver = fail
        self.assertEqual(503, self.call("/v1/payments", self.payment(), "unavailable")[0])
        self.jobs[0][1]()
        self.assertEqual("success", self.call("/v1/payments/p-1")[1]["outcome"])

    def test_real_scheduler_and_http_delivery_do_not_follow_redirects(self):
        seen = []
        received = threading.Event()

        class Receiver(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                raw = self.rfile.read(int(self.headers["Content-Length"]))
                seen.append((self.path, raw, dict(self.headers)))
                self.send_response(307)
                self.send_header("Location", "/redirect")
                self.end_headers()
                received.set()

        with ThreadingHTTPServer(("127.0.0.1", 0), Receiver) as receiver:
            thread = threading.Thread(target=receiver.serve_forever, daemon=True)
            thread.start()
            scheduler = Schedule()
            try:
                self.state.schedule = scheduler.add
                self.state.delay = 0
                self.state.deliver = destination(f"http://127.0.0.1:{receiver.server_port}{CALLBACK}", self.secret)
                self.assertEqual(202, self.call("/v1/payments", self.payment())[0])
                self.assertTrue(received.wait(5))
            finally:
                scheduler.close()
                scheduler.worker.join(5)
                receiver.shutdown()
                thread.join()
        self.assertEqual(1, len(seen))
        self.assertEqual(CALLBACK, seen[0][0])
        payload = json.loads(seen[0][1])
        headers = seen[0][2]
        timestamp = headers["X-PayLink-Mock-Timestamp"]
        delivery_id = headers["X-PayLink-Mock-Delivery-Id"]
        self.assertEqual("success", payload["outcome"])
        self.assertEqual(payload["eventId"], delivery_id)
        fields = (timestamp.encode("ascii"), delivery_id.encode("utf-8"), b"TopUpNet",
                  b"POST", seen[0][0].encode(), headers["Content-Type"].encode(), seen[0][1])
        canonical = b"PAYLINK-MOCK-CALLBACK-V1\n" + b"".join(
            str(len(field)).encode("ascii") + b":" + field for field in fields)
        expected = hmac.new(self.secret, canonical, hashlib.sha256).hexdigest()
        self.assertEqual("v1=" + expected, headers["X-PayLink-Mock-Signature"])
