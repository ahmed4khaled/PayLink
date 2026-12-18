"""HTTP tests for the PROPOSED water protocol."""

import threading
import unittest
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server import create_server, tag

TRACE = "00000000-0000-0000-0000-000000000001"


def message(quote=None, principal="100.00", correlation="p-1"):
    root = ET.Element(tag("PaymentRequest" if quote else "InquiryRequest"))
    ET.SubElement(root, tag("ServiceCode")).text = "water"
    ET.SubElement(root, tag("Correlation")).text = correlation if quote else TRACE
    fields = ET.SubElement(root, tag("SubscriberFields"))
    ET.SubElement(fields, tag("Field"), name="accountNumber").text = "A&B"
    if quote:
        ET.SubElement(root, tag("Principal"), currency="EGP").text = principal
        ET.SubElement(root, tag("QuotedEvidenceReference")).text = quote
    return ET.tostring(root, encoding="utf-8")


class AquaCoTests(unittest.TestCase):
    def test_pending_connection_capacity_for_quote_bursts(self):
        self.assertGreaterEqual(type(self.httpd).request_queue_size, 144)

    @classmethod
    def setUpClass(cls):
        cls.delays = []
        cls.httpd = create_server(("127.0.0.1", 0), cls.delays.append)
        cls.thread = threading.Thread(target=cls.httpd.serve_forever, daemon=True)
        cls.thread.start()
        cls.url = "http://127.0.0.1:" + str(cls.httpd.server_port)

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()
        cls.thread.join()

    def setUp(self):
        self.delays.clear()
        with self.httpd.bills.lock:
            self.httpd.bills.quotes.clear()
            self.httpd.bills.payments.clear()

    def call(self, path, data=None, scenario="success"):
        req = Request(self.url + "/v1/" + path, data=data, headers={
            "Content-Type": "application/xml", "X-Mock-Scenario": scenario})
        try:
            with urlopen(req, timeout=5) as reply:
                return reply.status, reply.read()
        except HTTPError as error:
            with error:
                return error.code, error.read()

    def quote(self):
        code, body = self.call("inquiries", message())
        self.assertEqual(200, code)
        xml = ET.fromstring(body)
        self.assertEqual("100.00", xml.findtext(tag("Principal")))
        self.assertEqual("QUOTED", xml.findtext(tag("Status")))
        self.assertEqual(TRACE, xml.findtext(tag("Correlation")))
        return xml.findtext(tag("EvidenceReference"))

    def test_health_and_stateless_quote_reference(self):
        with urlopen(self.url + "/health", timeout=5) as response:
            self.assertEqual(b'{"status":"UP"}', response.read())
        self.assertEqual(self.quote(), self.quote())
        self.assertEqual([2, 2], self.delays)

    def test_confirmation_replay_and_status_are_stable(self):
        ref = self.quote()
        accepted = self.call("payments", message(ref))
        self.assertEqual(accepted, self.call("payments", message(ref, "100")))
        result = ET.fromstring(accepted[1])
        self.assertEqual("CONFIRMED", result.findtext(tag("Status")))
        self.assertEqual("aq-p-1", result.findtext(tag("ProviderReference")))
        status = self.call("payments/p-1")
        self.assertEqual(status, self.call("payments/p-1"))
        xml = ET.fromstring(status[1])
        self.assertEqual(tag("StatusResponse"), xml.tag)
        self.assertEqual(result.findtext(tag("EvidenceReference")), xml.findtext(tag("EvidenceReference")))
        self.assertEqual(404, self.call("payments/unknown")[0])

    def test_over_bill_refusal_and_non_matching_quote(self):
        ref = self.quote()
        for bad in (message("never-issued"), message(ref, "99.99"), message(ref).replace(b"A&amp;B", b"C")):
            self.assertEqual(400, self.call("payments", bad)[0])
        result = ET.fromstring(self.call("payments", message(ref, "100.01"))[1])
        self.assertEqual("REJECTED", result.findtext(tag("Status")))
        self.assertEqual("amount-exceeds-bill", result.findtext(tag("ReasonCode")))
        self.assertEqual(409, self.call("payments", message(ref))[0])

    def test_invalid_xml_dtd_namespace_fields_and_money(self):
        inquiry = message()
        for data in (b"", b"<", b"<!DOCTYPE x>" + inquiry, ("<!DOCTYPE x>" + inquiry.decode()).encode("utf-16"),
                     inquiry.replace(b"aquaco:v1", b"other"), inquiry.replace(b"A&amp;B", b" "),
                     inquiry.replace(b"</aq:Field>", b"</aq:Field><aq:Field name='accountNumber'>X</aq:Field>"),
                     b"x" * 65537):
            self.assertEqual(400, self.call("inquiries", data)[0])
        ref = self.quote()
        for value in ("0", "NaN", "-12", "100.000", "1e2", "10000000000000000"):
            self.assertEqual(400, self.call("payments", message(ref, value))[0])
        self.assertEqual(400, self.call("payments", message(ref).replace(b"EGP", b"USD"))[0])
        self.assertFalse(self.httpd.bills.payments)

    def test_refused_and_ambiguous_responses(self):
        refused = ET.fromstring(self.call("inquiries", message(), "refused")[1])
        self.assertEqual("REFUSED", refused.findtext(tag("Status")))
        self.assertIsNone(refused.find(tag("Principal")))
        self.assertEqual(503, self.call("inquiries", message(), "unavailable")[0])
        ref = self.quote()
        self.assertEqual(503, self.call("payments", message(ref), "unavailable")[0])
        self.assertEqual(200, self.call("payments/p-1")[0])
        self.assertEqual(b"<broken", self.call("payments", message(ref), "malformed")[1])

    def test_concurrent_reuse_has_one_result(self):
        ref = self.quote()
        with ThreadPoolExecutor(max_workers=4) as pool:
            replies = list(pool.map(lambda _: self.call("payments", message(ref)), range(8)))
        self.assertEqual(1, len(set(replies)))
        self.assertEqual(200, replies[0][0])
        self.assertEqual(1, len(self.httpd.bills.payments))
