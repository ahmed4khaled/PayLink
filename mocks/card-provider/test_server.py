"""Contract and concurrency tests for the deterministic card mock."""

from concurrent.futures import ThreadPoolExecutor
from http.server import ThreadingHTTPServer
import json
import threading
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import server


class CardProviderMockTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.httpd = ThreadingHTTPServer(("127.0.0.1", 0), server.Handler)
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        cls.base = f"http://127.0.0.1:{cls.httpd.server_port}"

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()

    def setUp(self):
        with server.lock:
            server.charges.clear()

    def post(self, reference, amount="42.00", card="test_card_01", scenario="success"):
        payload = json.dumps({"merchantReference": reference, "amount": amount,
                              "cardReference": card}).encode()
        request = Request(self.base + "/v1/charges", payload, method="POST", headers={
            "Content-Type": "application/json", "Idempotency-Key": reference,
            "X-Mock-Scenario": scenario,
        })
        try:
            with urlopen(request, timeout=3) as response:
                return response.status, json.loads(response.read())
        except HTTPError as error:
            return error.code, json.loads(error.read())

    def get(self, reference):
        try:
            with urlopen(self.base + "/v1/charges/" + reference, timeout=3) as response:
                return response.status, json.loads(response.read())
        except HTTPError as error:
            return error.code, json.loads(error.read())

    def test_success_is_stable_and_duplicate_request_does_not_create_another_charge(self):
        status, first = self.post("merchant-success-1")
        duplicate_status, duplicate = self.post("merchant-success-1", scenario="declined")
        self.assertEqual(200, status)
        self.assertEqual(first, duplicate)
        self.assertEqual(200, duplicate_status)
        self.assertEqual("CONFIRMED", first["outcome"])
        self.assertEqual(first["providerTransactionReference"],
                         self.get("merchant-success-1")[1]["providerTransactionReference"])
        self.assertEqual(1, len(server.charges))

    def test_decline_and_unknown_are_queryable_and_never_become_success(self):
        self.assertEqual("DECLINED", self.post("merchant-declined", scenario="declined")[1]["outcome"])
        status, unknown = self.post("merchant-unknown", scenario="unknown")
        self.assertEqual(202, status)
        self.assertEqual("UNKNOWN", unknown["outcome"])
        self.assertEqual("UNKNOWN", self.get("merchant-unknown")[1]["outcome"])

    def test_conflicting_duplicate_is_rejected(self):
        self.post("merchant-conflict")
        status, response = self.post("merchant-conflict", amount="43.00")
        self.assertEqual(409, status)
        self.assertEqual("idempotency-conflict", response["reasonCode"])

    def test_invalid_request_and_temporary_failure_do_not_record_a_charge(self):
        self.assertEqual(400, self.post("merchant-invalid", card="4111111111111111")[0])
        status, _ = self.post("merchant-temporary", scenario="temporary-failure")
        self.assertEqual(503, status)
        self.assertEqual(404, self.get("merchant-temporary")[0])
        self.assertNotIn("merchant-temporary", server.charges)

    def test_invalid_amount_and_idempotency_header_are_rejected(self):
        self.assertEqual(400, self.post("merchant-precision", amount="1.001")[0])
        payload = json.dumps({"merchantReference": "merchant-key", "amount": "1.00",
                              "cardReference": "test_card_01"}).encode()
        request = Request(self.base + "/v1/charges", payload, method="POST", headers={
            "Content-Type": "application/json", "Idempotency-Key": "other-key",
        })
        with self.assertRaises(HTTPError) as error:
            urlopen(request, timeout=3)
        self.assertEqual(400, error.exception.code)

    def test_concurrent_identical_requests_converge_to_one_provider_transaction(self):
        with ThreadPoolExecutor(max_workers=12) as executor:
            responses = list(executor.map(lambda _n: self.post("merchant-concurrent"), range(12)))
        self.assertTrue(all(status == 200 for status, _ in responses))
        references = {response["providerTransactionReference"] for _, response in responses}
        self.assertEqual(1, len(references))
        self.assertEqual(1, len(server.charges))

    def test_timeout_after_charge_can_be_recovered_by_reference_lookup(self):
        import os
        old = os.environ.get("CARD_MOCK_TIMEOUT_DELAY_SECONDS")
        os.environ["CARD_MOCK_TIMEOUT_DELAY_SECONDS"] = "0.01"
        self.addCleanup(lambda: os.environ.pop("CARD_MOCK_TIMEOUT_DELAY_SECONDS", None)
                        if old is None else os.environ.__setitem__("CARD_MOCK_TIMEOUT_DELAY_SECONDS", old))
        self.assertEqual("CONFIRMED", self.post("merchant-timeout", scenario="timeout-after-charge")[1]["outcome"])
        self.assertEqual("CONFIRMED", self.get("merchant-timeout")[1]["outcome"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
