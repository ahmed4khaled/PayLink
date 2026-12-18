"""PROPOSED PayLink-owned AquaCo XML mock."""

import sys
import threading
import time
import xml.etree.ElementTree as ET
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.append(str(Path(__file__).resolve().parents[1]))
from mock_support import MockHandler, amount, evidence, require, subscriber, token, trace

NS = "urn:paylink:mock:aquaco:v1"
ET.register_namespace("aq", NS)
BILL = "100.00"  # Sample water bill only.


def tag(name):
    return "{" + NS + "}" + name


def parse(xml, payment):
    # Decode as UTF-8 before this check. Reject all DTD/entity declarations and encoding switches.
    require("<!" not in xml and "\0" not in xml)
    root = ET.fromstring(xml)
    require(root.tag == tag("PaymentRequest" if payment else "InquiryRequest") and not root.attrib)
    names = ["ServiceCode", "Correlation", "SubscriberFields"]
    if payment:
        names.extend(["Principal", "QuotedEvidenceReference"])
    require([item.tag for item in root] == list(map(tag, names)))
    require(not (root.text or "").strip() and not any((item.tail or "").strip() for item in root))
    require(not root[0].attrib and not root[1].attrib and not root[2].attrib and not (root[2].text or "").strip())
    require(all(not len(item) for item in root if item is not root[2]))
    service = token(root[0].text)
    correlation = token(root[1].text) if payment else trace(root[1].text)
    fields = {}
    for field in root[2]:
        require(field.tag == tag("Field") and set(field.attrib) == {"name"} and not len(field)
                and not (field.tail or "").strip() and field.get("name") not in fields)
        fields[field.get("name")] = field.text
    subscriber(fields)
    if payment:
        require(root[3].attrib == {"currency": "EGP"} and not root[4].attrib)
        amount(root[3].text)
        return service, correlation, fields, root[3].text, token(root[4].text, 128)
    return service, correlation, fields


def response(name, service, correlation, fields, status, reason, principal="", quote=""):
    root = ET.Element(tag(name))
    for key, value in (("Status", status), ("ReasonCode", reason), ("Correlation", correlation),
                       ("ServiceCode", service)):
        ET.SubElement(root, tag(key)).text = value
    container = ET.SubElement(root, tag("SubscriberFields"))
    for key, value in sorted(fields.items()):
        ET.SubElement(container, tag("Field"), name=key).text = value
    if principal:
        ET.SubElement(root, tag("Principal"), currency="EGP").text = principal
    if quote:
        ET.SubElement(root, tag("QuotedEvidenceReference")).text = quote
        ET.SubElement(root, tag("ProviderReference")).text = "aq-" + correlation
    ref = evidence("aq-p-" if quote else "aq-q-", correlation, status, service, fields, principal, quote)
    ET.SubElement(root, tag("EvidenceReference")).text = ref
    return ET.tostring(root, encoding="utf-8"), ref


def error(status, code):
    return status, ("<Error xmlns=\"" + NS + "\">" + code + "</Error>").encode()


class WaterBills:
    def __init__(self):
        self.lock = threading.Lock()
        self.quotes = {}
        self.payments = {}

    def inquiry(self, service, correlation, fields, refused):
        result = ("REFUSED", "subscriber-not-found", "") if refused else ("QUOTED", "quoted", BILL)
        body, ref = response("InquiryResponse", service, correlation, fields, *result)
        if not refused:
            with self.lock:
                self.quotes[ref] = (service, fields, BILL)
        return 200, body

    def submit(self, service, correlation, fields, principal, quote):
        intent = (service, fields, amount(principal), quote)
        with self.lock:
            existing = self.payments.get(correlation)
            if existing:
                if existing[0] != intent:
                    return error(409, "CORRELATION_REUSED")
                return 200, existing[1]
            bill = self.quotes.get(quote)
            if not bill or bill[:2] != (service, fields):
                return error(400, "INVALID_QUOTE")
            due = amount(bill[2])
            if amount(principal) < due:
                return error(400, "QUOTE_MISMATCH")
            status, reason = (("REJECTED", "amount-exceeds-bill") if amount(principal) > due
                              else ("CONFIRMED", "confirmed"))
            args = (service, correlation, fields, status, reason, principal, quote)
            body, _ = response("PaymentResponse", *args)
            self.payments[correlation] = (intent, body, response("StatusResponse", *args)[0], time.time_ns())
            return 200, body

    def status(self, correlation):
        with self.lock:
            item = self.payments.get(correlation)
        return (200, item[2]) if item else error(404, "STATUS_NOT_FOUND")


class ProviderServer(ThreadingHTTPServer):
    # Hold connection bursts in the kernel instead of dropping them before the mock can accept.
    request_queue_size = 256


class Handler(MockHandler):
    def do_GET(self):
        if self.path == "/health":
            return self.respond(200, {"status": "UP"})
        try:
            require(self.path.startswith("/v1/payments/"))
            result = self.server.bills.status(token(self.path.removeprefix("/v1/payments/")))
        except ValueError:
            result = error(400, "INVALID_REQUEST")
        self.respond(*result, "application/xml")

    def do_POST(self):
        try:
            require(self.path in ("/v1/inquiries", "/v1/payments"))
            payment = self.path == "/v1/payments"
            request = parse(self.body("application/xml"), payment)
            scenario = self.headers.get("X-Mock-Scenario", "success")
            require(scenario in ("success", "malformed", "unavailable") or (not payment and scenario == "refused"))
            if payment:
                result = self.server.bills.submit(*request)
            else:
                result = self.server.bills.inquiry(*request, refused=scenario == "refused")
            if result[0] == 200 and scenario == "unavailable":
                result = error(503, "PROVIDER_BUSY")
            if result[0] == 200 and scenario == "malformed":
                result = 200, b"<broken"
            self.server.delay(2)  # Lower end of the brief's 2–4 second range, outside the state lock.
        except (ValueError, ET.ParseError):
            result = error(400, "INVALID_REQUEST")
        self.respond(*result, "application/xml")


def create_server(address, delay=time.sleep):
    server = ProviderServer(address, Handler)
    server.bills = WaterBills()
    server.delay = delay
    return server


if __name__ == "__main__":
    create_server(("0.0.0.0", 8082)).serve_forever()
