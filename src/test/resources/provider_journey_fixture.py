"""Testcontainers-only fault selection for real provider HTTP handlers."""
import os
import sys
import threading

import server


def water():
    app = server.create_server(("0.0.0.0", 8082))
    submit = app.bills.submit
    completed = threading.Event()

    def inject(service, correlation, fields, principal, quote):
        meter = fields.get("meterNumber")
        if meter == "WATER-REFUSED":
            with app.bills.lock:
                # The water bill changed between inquiry and submission.
                app.bills.quotes[quote] = (service, fields, "99.99")
        result = submit(service, correlation, fields, principal, quote)
        if meter == "WATER-TIMEOUT":
            completed.wait(6)
        return result

    app.bills.submit = inject
    app.serve_forever()


def mobile():
    schedule = server.Schedule()
    callback = server.destination("http://127.0.0.1:8080" + server.CALLBACK,
                                  os.environ["TOPUPNET_MOCK_CALLBACK_SECRET"].encode())
    state = server.TopUps("100.00", 0, schedule.add, callback)
    submit = state.submit

    def inject(request, scenario):
        if request["subscriberFields"].get("meterNumber") == "MOBILE-AMBIGUOUS":
            scenario = "unavailable"
        return submit(request, scenario)

    state.submit = inject
    server.create_server(("0.0.0.0", 8083), state).serve_forever()


if __name__ == "__main__":
    {"aquaco": water, "topupnet": mobile}[sys.argv[1]]()
