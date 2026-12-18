"""Shared PROPOSED PayLink mock fixtures. No production credentials or financial policy."""

import hashlib
import json
import re
import unicodedata
from decimal import Decimal
from http.server import BaseHTTPRequestHandler
from uuid import UUID


def require(condition):
    if not condition:
        raise ValueError("Invalid mock request")


def token(value, limit=64):
    require(isinstance(value, str) and len(value) <= limit
            and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:-]*", value))
    return value


def trace(value):
    require(str(UUID(token(value))) == value and UUID(value).int != 0)
    return value


def subscriber(fields):
    require(isinstance(fields, dict) and 1 <= len(fields) <= 16)
    for key, value in fields.items():
        token(key)
        require(isinstance(value, str) and value.strip() == value and 1 <= len(value) <= 128
                and not any(unicodedata.category(c) in ("Cc", "Cs") for c in value))
    return fields


def amount(value):
    require(isinstance(value, str) and re.fullmatch(r"(?:0|[1-9][0-9]{0,15})(?:\.[0-9]{1,2})?", value))
    parsed = Decimal(value)
    require(parsed > 0)
    return parsed


def evidence(prefix, correlation, outcome, service, fields, principal="", quote=""):
    parts = [prefix, correlation, outcome, service, principal, quote]
    for key, value in sorted(fields.items()):
        parts.extend((key, value))
    return prefix + hashlib.sha256("\0".join(parts).encode("utf-8")).hexdigest()


class MockHandler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def body(self, media_type):
        require(self.headers.get_content_type() == media_type and not self.headers.get("Transfer-Encoding"))
        require(len(self.headers.get_all("Content-Length", [])) == 1)
        length = int(self.headers["Content-Length"])
        require(0 < length <= 65536)
        raw = self.rfile.read(length)
        require(len(raw) == length)
        return raw.decode("utf-8")

    def respond(self, status, body, media_type="application/json"):
        if isinstance(body, dict):
            body = json.dumps(body, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", media_type + "; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass
