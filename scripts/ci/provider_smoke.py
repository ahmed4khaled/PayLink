"""Exercise all mock networks from the API container and check the real receipt store."""

import json
import os
import subprocess
import time
import uuid
import xml.etree.ElementTree as ET


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


def execute(service, *args, data=None):
    return subprocess.run(["docker", "compose", "exec", "-T", service, *args],
                          input=data, stdout=subprocess.PIPE, check=True, timeout=60).stdout.strip()


def call(host, path, data=None, scenario=None):
    options = ["curl", "-fsS", "--max-time", "10"]
    if scenario:
        options.extend(["-H", "X-Mock-Scenario: " + scenario])
    if data is not None:
        media = "application/xml" if isinstance(data, bytes) else "application/json"
        options.extend(["-H", "Content-Type: " + media, "--data-binary", "@-"])
        if isinstance(data, dict):
            data = json.dumps(data).encode()
    return execute("api", *options, "http://" + host + path, data=data)


def water(trace):
    host = "aquaco-mock:8082"
    namespace = "urn:paylink:mock:aquaco:v1"
    fields = '<SubscriberFields><Field name="accountNumber">fixture</Field></SubscriberFields>'

    def request(name, correlation, extra=""):
        return (f'<{name} xmlns="{namespace}"><ServiceCode>water</ServiceCode>'
                f'<Correlation>{correlation}</Correlation>{fields}{extra}</{name}>').encode()

    quote = ET.fromstring(call(host, "/v1/inquiries", request("InquiryRequest", trace)))
    tag = "{" + namespace + "}"
    check(quote.findtext(tag + "Status") == "QUOTED", "Expected AquaCo quote")
    reference = quote.findtext(tag + "EvidenceReference")
    payment = request("PaymentRequest", "water-" + trace,
                      '<Principal currency="EGP">100.01</Principal>'
                      f'<QuotedEvidenceReference>{reference}</QuotedEvidenceReference>')
    refusal = ET.fromstring(call(host, "/v1/payments", payment))
    check(refusal.findtext(tag + "ReasonCode") == "amount-exceeds-bill", "Missing AquaCo refusal")
    status = ET.fromstring(call(host, "/v1/payments/water-" + trace))
    check(status.findtext(tag + "Status") == "REJECTED" and status.findtext(tag + "EvidenceReference")
          == refusal.findtext(tag + "EvidenceReference"), "AquaCo status mismatch")
    print("PASS AquaCo quote, overpayment refusal and status")


def mobile(trace):
    host = "topupnet-mock:8083"
    response = execute("api", "curl", "-sS", "--max-time", "10", "-o", "/dev/null", "-w", "%{http_code}",
                       "-H", "Content-Type: application/json", "--data-binary", "{}",
                       "http://localhost:8080/api/v1/callbacks/topupnet")
    check(response == b"401", "Unsigned callback should fail before JSON validation")
    inquiry = {"traceId": trace, "providerServiceCode": "mobile", "subscriberFields": {"account": "fixture"}}
    quote = json.loads(call(host, "/v1/inquiries", inquiry))
    correlation = "mobile-" + trace
    payment = dict(inquiry, correlation=correlation, principal=quote["principal"], currency=quote["currency"],
                   quotedEvidenceReference=quote["evidenceReference"])
    del payment["traceId"]
    accepted = json.loads(call(host, "/v1/payments", payment, "duplicate"))
    check(accepted["outcome"] == "accepted", "Expected TopUpNet acceptance")
    sql = ("SELECT count(*) FROM biller_callback_receipts WHERE provider_code='TopUpNet' "
           f"AND provider_correlation='{correlation}' AND event_kind='CONFIRMED' "
           f"AND event_id='tn-event-{correlation}' AND provider_transaction_reference='tn-{correlation}'")
    deadline = time.monotonic() + 60
    while True:
        count = execute("db", "psql", "-U", os.environ["POSTGRES_USER"], "-d", os.environ["POSTGRES_DB"],
                        "-Atc", sql)
        if count == b"1":
            break
        check(count == b"0" and time.monotonic() < deadline, "Expected a single TopUpNet receipt")
        time.sleep(1)
    status = json.loads(call(host, "/v1/payments/" + correlation))
    check(status["outcome"] == "success" and status["correlation"] == correlation,
          "TopUpNet status mismatch")
    receipt = execute("db", "psql", "-U", os.environ["POSTGRES_USER"], "-d", os.environ["POSTGRES_DB"],
                      "-Atc", "SELECT evidence_reference FROM biller_callback_receipts "
                      f"WHERE provider_code='TopUpNet' AND event_id='tn-event-{correlation}'")
    check(receipt.decode() == status["evidenceReference"], "Status and signed callback evidence differ")
    print("PASS unsigned callback rejected and signed TopUpNet receipt matches final status evidence")

    lost = dict(payment, correlation="lost-" + trace)
    reply = json.loads(call(host, "/v1/payments", lost, "missing"))
    check(reply["outcome"] == "accepted", "Expected lost callback scenario to accept submission")
    deadline = time.monotonic() + 60
    while True:
        result = json.loads(call(host, "/v1/payments/" + lost["correlation"]))
        if result["outcome"] != "pending":
            break
        check(time.monotonic() < deadline, "Lost callback scenario did not finalize")
        time.sleep(1)
    check(result["outcome"] == "success" and result["correlation"] == lost["correlation"]
          and result["providerTransactionReference"] == reply["providerTransactionReference"]
          and result["evidenceReference"].startswith("tn-p-"), "Lost callback status evidence mismatch")
    count = execute("db", "psql", "-U", os.environ["POSTGRES_USER"], "-d", os.environ["POSTGRES_DB"],
                    "-Atc", "SELECT count(*) FROM biller_callback_receipts "
                    f"WHERE provider_code='TopUpNet' AND provider_correlation='lost-{trace}'")
    check(count == b"0", "Suppressed callback unexpectedly produced a receipt")
    print("PASS status inquiry recovered TopUpNet evidence with delivery suppressed")


def main():
    trace = str(uuid.uuid4())
    for host in ("electroco-mock:8081", "aquaco-mock:8082", "topupnet-mock:8083"):
        check(json.loads(call(host, "/health"))["status"] == "UP", "Provider health failed")
    electro = json.loads(call("electroco-mock:8081", "/v1/inquiries", {
        "traceId": trace, "providerServiceCode": "electricity", "meterNumber": "fixture"}))
    check(electro["outcome"] == "QUOTED", "Expected ElectroCo quote")
    print("PASS API container reaches all three mock health endpoints and ElectroCo inquiry")
    water(trace)
    mobile(trace)


if __name__ == "__main__":
    main()
