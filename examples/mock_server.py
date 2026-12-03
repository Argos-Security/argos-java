#!/usr/bin/env python3
"""Offline Argos API stub used to verify the Java quick start.

Run: python3 examples/mock_server.py 18080
Then: ARGOS_BASE_URL=http://127.0.0.1:18080 ./gradlew quickstart
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

ENV_ID = "11111111-1111-1111-1111-111111111111"


class Handler(BaseHTTPRequestHandler):
    def _json(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/api/v1/me"):
            self._json(200, {"environment_id": ENV_ID, "org_id": "org_demo"})
        elif self.path.startswith("/health"):
            self._json(200, {"status": "ok"})
        elif "/blocklist/ip/check" in self.path:
            self._json(200, {"blocked": False, "reason": ""})
        else:
            self._json(404, {"error": "not found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length:
            self.rfile.read(length)
        if self.path == "/api/v1/ingest":
            self._json(200, {
                "id": "evt_demo_1",
                "event_id": "evt_demo_1",
                "session_id": "sess_demo",
                "environment_id": ENV_ID,
                "time": "2026-12-03T10:15:30Z",
                "signal": "ALLOW",
                "decision": {"verdict": "allow", "reason": "no threat signals"},
                "anomaly_score": 0.07,
            })
        elif self.path == "/api/v1/ingest/batch":
            self._json(200, {"event_ids": ["evt_demo_1"]})
        else:
            self._json(404, {"error": "not found"})

    def log_message(self, fmt, *args):
        sys.stderr.write("[mock-argos] " + (fmt % args) + "\n")


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 18080
    HTTPServer(("127.0.0.1", port), Handler).serve_forever()
