"""HTTP contract tests for the standalone ElectroCo V1 mock."""

import json
import hashlib
import hmac
import os
import queue
import threading
import time
import unittest
from http.server import ThreadingHTTPServer
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import server


class ElectroCoMockTests(unittest.TestCase):
    def test_pending_connection_capacity_for_quote_bursts(self):
        self.assertGreaterEqual(server.ProviderServer.request_queue_size, 144)

    @classmethod
    def setUpClass(cls):
        os.environ["ELECTROCO_V2_MOCK_SIGNING_SECRET"] = "test-only-electroco-v2-secret"
        cls.httpd = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = "http://127.0.0.1:" + str(cls.httpd.server_address[1])

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        cls.thread.join(timeout=2)

    def setUp(self):
        with server.lock:
            server.evidence_records.clear()
            server.payments.clear()
            server.callback_receipts.clear()
            server.v2_payments.clear()
            server.v2_quotes.clear()

    def test_callback_accept_duplicate_and_conflict(self):
        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "meter-a",
            "traceId": "trace-a",
        })
        payment = self.post("/v1/payments", self.payment_body(quote["evidence"]["reference"], "meter-a"),
                            "success")
        callback = {
            "correlation": payment["correlation"],
            "eventId": "callback-1",
            "providerTransactionReference": "tx-1",
            "outcome": "CONFIRMED",
            "reasonCode": "confirmed",
            "occurredAt": "2026-12-17T12:00:00Z",
            "evidence": {"reference": "ev-callback-1"},
        }
        first = self.post_callback(callback)
        duplicate = self.post_callback(callback)
        conflicting = dict(callback)
        conflicting["providerTransactionReference"] = "tx-2"
        with self.assertRaises(HTTPError) as error:
            self.post_callback(conflicting)

        self.assertEqual("ACCEPTED", first["disposition"])
        self.assertEqual("DUPLICATE", duplicate["disposition"])
        self.assertEqual(409, error.exception.code)

    def test_callback_rejects_unknown_correlation_and_missing_evidence(self):
        with self.assertRaises(HTTPError) as unknown_error:
            self.post_callback({
                "correlation": "unknown-payment",
                "eventId": "callback-unknown",
                "outcome": "PENDING",
                "reasonCode": "pending",
            })

        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "meter-a",
            "traceId": "trace-a",
        })
        self.post("/v1/payments", self.payment_body(quote["evidence"]["reference"], "meter-a"), "success")
        with self.assertRaises(HTTPError) as evidence_error:
            self.post_callback({
                "correlation": "payment-1",
                "eventId": "callback-no-evidence",
                "outcome": "CONFIRMED",
                "reasonCode": "confirmed",
            })
        self.assertEqual(404, unknown_error.exception.code)
        self.assertEqual(400, evidence_error.exception.code)

    def test_quote_submit_and_status_preserve_evidence_and_correlation(self):
        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "0012345678",
            "traceId": "00000000-0000-0000-0000-000000000001",
        })
        self.assertEqual("QUOTED", quote["outcome"])
        quote_ref = quote["evidence"]["reference"]
        payment = self.post("/v1/payments", self.payment_body(quote_ref), "success")
        status = self.get("/v1/payments/payment-1")

        self.assertEqual("CONFIRMED", payment["outcome"])
        self.assertEqual("payment-1", payment["correlation"])
        self.assertEqual(payment, status)
        self.assertEqual("PAYMENT", payment["evidence"]["operation"])
        self.assertEqual("payment-1", payment["evidence"]["correlation"])

    def test_quote_evidence_cannot_be_used_for_different_operation_data(self):
        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "meter-a", "traceId": "trace-a",
        })
        body = self.payment_body(quote["evidence"]["reference"], "meter-b")

        with self.assertRaises(HTTPError) as error:
            self.post("/v1/payments", body)

        self.assertEqual(400, error.exception.code)

    def test_refusal_and_unavailable_scenarios_are_deterministic(self):
        request = {"providerServiceCode": "electricity", "meterNumber": "meter-a", "traceId": "trace-a"}
        refused = self.post("/v1/inquiries", request, "refused")
        self.assertEqual("REFUSED", refused["outcome"])
        self.assertEqual("INQUIRY", refused["evidence"]["operation"])

        with self.assertRaises(HTTPError) as error:
            self.post("/v1/inquiries", request, "unavailable")
        self.assertEqual(503, error.exception.code)

    def test_same_correlation_with_different_request_is_rejected(self):
        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "meter-a", "traceId": "trace-a",
        })
        body = self.payment_body(quote["evidence"]["reference"], "meter-a")
        self.post("/v1/payments", body)
        changed = dict(body)
        changed["meterNumber"] = "meter-b"
        changed_quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "meter-b", "traceId": "trace-b",
        })
        changed["quotedEvidenceReference"] = changed_quote["evidence"]["reference"]

        with self.assertRaises(HTTPError) as error:
            self.post("/v1/payments", changed)
        self.assertEqual(409, error.exception.code)

    def test_v2_signed_inquiry_payment_and_status_use_piasters(self):
        quote = self.post_signed("/v2/bills/inquiry", {
            "serviceCode": "electricity", "subscriberId": "0012345678", "requestId": "trace-v2",
        })
        self.assertEqual(10000, quote["amountPiasters"])
        self.assertEqual("trace-v2", quote["evidence"]["correlationId"])
        payment = self.post_signed("/v2/payments", {
            "correlationId": "payment-v2", "serviceCode": "electricity",
            "subscriberId": "0012345678", "amountPiasters": 10000,
            "quoteReference": quote["evidence"]["providerReference"],
        })
        path = "/v2/payments/payment-v2"
        with self.assertRaises(HTTPError) as missing:
            self.get(path)
        self.assertEqual(401, missing.exception.code)
        sig = hmac.new(b"test-only-electroco-v2-secret", ("GET\n" + path).encode(), hashlib.sha256).hexdigest()
        with urlopen(Request(self.base + path, headers={"X-ElectroCo-Signature": sig}), timeout=3) as reply:
            status = json.loads(reply.read())
        self.assertEqual("CONFIRMED", payment["result"])
        self.assertEqual(payment, status)

    def test_v2_rejects_missing_invalid_modified_and_malformed_signatures(self):
        body = json.dumps({"serviceCode": "electricity", "subscriberId": "meter",
                           "requestId": "trace"}, separators=(",", ":")).encode()
        for signature in (None, "bad", "0" * 64):
            headers = {"Content-Type": "application/json"}
            if signature is not None:
                headers["X-ElectroCo-Signature"] = signature
            request = Request(self.base + "/v2/bills/inquiry", data=body, headers=headers, method="POST")
            with self.assertRaises(HTTPError) as error:
                urlopen(request, timeout=3)
            self.assertEqual(401, error.exception.code)
        valid = hmac.new(b"test-only-electroco-v2-secret", body, hashlib.sha256).hexdigest()
        request = Request(self.base + "/v2/bills/inquiry", data=body + b" ",
                          headers={"Content-Type": "application/json", "X-ElectroCo-Signature": valid},
                          method="POST")
        with self.assertRaises(HTTPError) as modified_error:
            urlopen(request, timeout=3)
        self.assertEqual(401, modified_error.exception.code)

        for invalid_amount in (1.5, 9223372036854775808):
            with self.assertRaises(HTTPError) as amount_error:
                self.post_signed("/v2/payments", {
                    "correlationId": "bad-amount", "serviceCode": "electricity",
                    "subscriberId": "meter", "amountPiasters": invalid_amount,
                    "quoteReference": "missing-quote",
                })
            self.assertEqual(400, amount_error.exception.code)

    def test_concurrent_different_requests_with_same_correlation_conflict(self):
        requests = []
        for meter, trace in (("meter-a", "trace-a"), ("meter-b", "trace-b")):
            quote = self.post("/v1/inquiries", {
                "providerServiceCode": "electricity", "meterNumber": meter, "traceId": trace,
            })
            body = self.payment_body(quote["evidence"]["reference"], meter)
            body["correlation"] = "payment-concurrent"
            requests.append(body)

        start = threading.Barrier(3)
        results = queue.Queue()

        def submit_concurrently(body):
            try:
                start.wait(timeout=3)
                request = Request(self.base + "/v1/payments", data=json.dumps(body).encode(),
                                  headers={"Content-Type": "application/json"}, method="POST")
                with urlopen(request, timeout=3) as response:
                    results.put((response.status, json.loads(response.read())))
            except HTTPError as error:
                with error:
                    results.put((error.code, json.loads(error.read())))
            except Exception as error:
                results.put(error)

        workers = [threading.Thread(target=submit_concurrently, args=(body,)) for body in requests]
        for worker in workers:
            worker.start()
        start.wait(timeout=3)
        for worker in workers:
            worker.join(timeout=5)
        self.assertFalse(any(worker.is_alive() for worker in workers))

        outcomes = [results.get_nowait() for _ in workers]
        for outcome in outcomes:
            if isinstance(outcome, Exception):
                self.fail("Concurrent submit failed: " + repr(outcome))
        self.assertEqual([200, 409], sorted(status for status, _ in outcomes))
        conflict = next(body for status, body in outcomes if status == 409)
        self.assertEqual("correlation-reused", conflict["reasonCode"])

    def test_submit_scenarios_and_delayed_payment_are_recorded_before_response(self):
        quote = self.post("/v1/inquiries", {
            "providerServiceCode": "electricity", "meterNumber": "0012345678", "traceId": "trace-a",
        })
        for scenario, expected in (("refused", "DEFINITIVELY_FAILED"),
                                   ("pending", "PENDING"), ("uncertain", "UNCERTAIN")):
            body = self.payment_body(quote["evidence"]["reference"])
            body["correlation"] = "payment-" + scenario
            result = self.post("/v1/payments", body, scenario)
            self.assertEqual(expected, result["outcome"])
            if scenario == "pending":
                self.assertEqual(body["correlation"], result["evidence"]["correlation"])
                self.assertEqual("PENDING", result["evidence"]["result"])
                self.assertEqual(result["operationData"], result["evidence"]["operationData"])
        delayed_body = self.payment_body(quote["evidence"]["reference"])
        delayed_body["correlation"] = "payment-delayed"
        started = threading.Event()
        post_result = queue.Queue()

        def delayed_submit():
            request = Request(self.base + "/v1/payments", data=json.dumps(delayed_body).encode(),
                              headers={"Content-Type": "application/json", "X-Mock-Scenario": "delay-12s"},
                              method="POST")
            started.set()
            try:
                with urlopen(request, timeout=15) as response:
                    post_result.put((response.status, json.loads(response.read())))
            except HTTPError as error:
                with error:
                    post_result.put(error)
            except Exception as error:
                post_result.put(error)

        worker = threading.Thread(target=delayed_submit, daemon=True)
        worker.start()
        self.assertTrue(started.wait(1))
        deadline = time.monotonic() + 3
        while time.monotonic() < deadline:
            try:
                status = self.get("/v1/payments/payment-delayed")
                break
            except HTTPError:
                time.sleep(0.05)
        else:
            self.fail("Delayed payment was not registered before its response")
        self.assertEqual("CONFIRMED", status["outcome"])
        self.assertTrue(worker.is_alive(), "Delayed POST completed before status observed the payment")
        worker.join(timeout=13)
        self.assertFalse(worker.is_alive())
        result = post_result.get(timeout=1)
        if isinstance(result, Exception):
            self.fail("Delayed POST failed: " + repr(result))
        self.assertEqual(200, result[0])
        self.assertEqual("CONFIRMED", result[1]["outcome"])

    def post(self, path, body, scenario=None):
        headers = {"Content-Type": "application/json"}
        if scenario:
            headers["X-Mock-Scenario"] = scenario
        request = Request(self.base + path, data=json.dumps(body).encode(), headers=headers, method="POST")
        with urlopen(request, timeout=3) as response:
            return json.loads(response.read())

    def post_callback(self, body):
        request = Request(self.base + "/v1/callbacks/electroco",
                          data=json.dumps(body).encode(),
                          headers={"Content-Type": "application/json"},
                          method="POST")
        with urlopen(request, timeout=3) as response:
            return json.loads(response.read())

    def get(self, path):
        with urlopen(self.base + path, timeout=3) as response:
            return json.loads(response.read())

    def post_signed(self, path, body, scenario=None):
        raw = json.dumps(body, separators=(",", ":")).encode()
        signature = hmac.new(b"test-only-electroco-v2-secret", raw, hashlib.sha256).hexdigest()
        headers = {"Content-Type": "application/json", "X-ElectroCo-Signature": signature}
        if scenario:
            headers["X-Mock-Scenario"] = scenario
        request = Request(self.base + path, data=raw, headers=headers, method="POST")
        with urlopen(request, timeout=3) as response:
            return json.loads(response.read())

    @staticmethod
    def payment_body(evidence_reference, meter="0012345678"):
        return {
            "correlation": "payment-1", "providerServiceCode": "electricity", "meterNumber": meter,
            "principal": "100.00", "quotedEvidenceReference": evidence_reference,
        }


if __name__ == "__main__":
    unittest.main()
