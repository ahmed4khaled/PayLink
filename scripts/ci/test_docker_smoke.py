"""Regression tests for Docker smoke health assertions."""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import unittest

from docker_smoke import SmokeCheckError, wait_for_health


class SmokeHandler(BaseHTTPRequestHandler):
    status_code = 200
    response_body = {"status": "UP"}

    def do_GET(self) -> None:
        payload = json.dumps(self.response_body).encode("utf-8")
        self.send_response(self.status_code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, _format: str, *_args: object) -> None:
        pass


class DockerSmokeTests(unittest.TestCase):
    def check_fixture(self, status_code: int, response_body: dict) -> None:
        handler = type("TestSmokeHandler", (SmokeHandler,), {
            "status_code": status_code, "response_body": response_body,
        })
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        url = f"http://127.0.0.1:{server.server_port}/actuator/health"
        wait_for_health(url, "fixture", timeout=0.05, request_timeout=0.1, require_database=True, interval=0.01)

    def test_healthy_service_passes(self) -> None:
        self.check_fixture(200, {"status": "UP", "components": {"db": {"status": "UP"}}})

    def test_unavailable_service_fails(self) -> None:
        with self.assertRaisesRegex(SmokeCheckError, "did not become healthy"):
            self.check_fixture(503, {"status": "DOWN"})

    def test_incorrect_expected_status_fails(self) -> None:
        with self.assertRaisesRegex(SmokeCheckError, "received 'DOWN'"):
            self.check_fixture(200, {"status": "DOWN"})

    def test_database_not_ready_fails(self) -> None:
        with self.assertRaisesRegex(SmokeCheckError, "PostgreSQL health UP"):
            self.check_fixture(200, {"status": "UP", "components": {"db": {"status": "DOWN"}}})


if __name__ == "__main__":
    unittest.main(verbosity=2)
