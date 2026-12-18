"""Regression tests for Docker smoke health assertions."""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import unittest
from unittest.mock import call, patch

from docker_smoke import SmokeCheckError, run_smoke, wait_for_health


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

    @patch("docker_smoke.get_json", return_value={"openapi": "3.1.0", "paths": {}})
    @patch("docker_smoke.wait_for_health")
    def test_smoke_checks_database_electroco_and_card_provider(
        self, wait_for_health_mock, _get_json_mock
    ) -> None:
        run_smoke(
            "http://api", "http://electroco", 10, 2,
            card_provider_base_url="http://card-provider",
        )

        self.assertEqual(
            wait_for_health_mock.call_args_list,
            [
                call("http://api/actuator/health", "PayLink application", 10, 2,
                     require_database=True),
                call("http://electroco/health", "ElectroCo V1 mock", 10, 2),
                call("http://card-provider/health", "Card provider mock", 10, 2),
            ],
        )

    @patch("docker_smoke.get_json", return_value={"openapi": "3.1.0", "paths": {}})
    @patch("docker_smoke.wait_for_health")
    def test_separate_database_check_can_be_selected(self, wait_for_health_mock, _get_json_mock) -> None:
        run_smoke(
            "http://api", "http://electroco", 10, 2,
            require_database_health=False,
        )

        self.assertFalse(wait_for_health_mock.call_args_list[0].kwargs["require_database"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
