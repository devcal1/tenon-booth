"""HTTP API for the booth app (JSON, one shared token per booth).

    GET    /health                      no auth; {"ok": true, "version": ...}
    GET    /v1/status                   printer state, problem, media type/width, remaining, capacity, low, queue
    PUT    /v1/jobs/<id>?mode=4x6-div2&copies=2   body: the PNG/JPEG sheet. 201 new, 200 already known
    GET    /v1/jobs/<id>                job state and sheets printed
    DELETE /v1/jobs/<id>                cancel if still queued
    POST   /v1/fake                     only with --fake: {"code": 1100, "remaining": 5, "offline": false}

Auth: header "Authorization: Bearer <token>".
"""

from __future__ import annotations

import hmac
import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from . import VERSION
from .jobs import JobQueue
from .printer import FakePrinter

MAX_BYTES = 40 * 1024 * 1024
JOB_PATH = re.compile(r"^/v1/jobs/([A-Za-z0-9_-]{1,80})$")


def make_server(queue: JobQueue, token: str, host: str = "0.0.0.0", port: int = 8631) -> ThreadingHTTPServer:
    class Handler(BaseHTTPRequestHandler):
        server_version = f"tenon-print-agent/{VERSION}"

        def log_message(self, fmt, *args):  # quieter; systemd keeps stderr
            pass

        def _send(self, code: int, body: dict) -> None:
            data = json.dumps(body).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authed(self) -> bool:
            got = self.headers.get("Authorization", "")
            if hmac.compare_digest(got.encode(), f"Bearer {token}".encode()):
                return True
            self._send(401, {"error": "unauthorised"})
            return False

        def _status(self) -> dict:
            s = queue.status().to_json()
            s["queue"] = queue.pending()
            s["printingJob"] = queue.current
            return s

        def do_GET(self):
            path = urlparse(self.path).path
            if path == "/health":
                return self._send(200, {"ok": True, "version": VERSION})
            if not self._authed():
                return
            if path == "/v1/status":
                return self._send(200, self._status())
            if (m := JOB_PATH.match(path)):
                j = queue.get(m.group(1))
                return self._send(200, j.to_json()) if j else self._send(404, {"error": "no such job"})
            self._send(404, {"error": "not found"})

        def do_PUT(self):
            if not self._authed():
                return
            u = urlparse(self.path)
            m = JOB_PATH.match(u.path)
            if not m:
                return self._send(404, {"error": "not found"})
            q = parse_qs(u.query)
            mode = (q.get("mode") or [""])[0]
            try:
                copies = int((q.get("copies") or ["1"])[0])
            except ValueError:
                return self._send(400, {"error": "copies must be a number"})
            length = int(self.headers.get("Content-Length") or 0)
            if not mode:
                return self._send(400, {"error": "mode is required"})
            if not 0 < length <= MAX_BYTES:
                return self._send(400 if length == 0 else 413, {"error": "sheet image missing or too large"})
            data = self.rfile.read(length)
            if not (data.startswith(b"\x89PNG") or data.startswith(b"\xff\xd8")):
                return self._send(415, {"error": "sheet must be PNG or JPEG"})
            try:
                job, created = queue.submit(m.group(1), mode, copies, data)
            except ValueError as e:
                return self._send(400, {"error": str(e)})
            self._send(201 if created else 200, job.to_json())

        def do_DELETE(self):
            if not self._authed():
                return
            m = JOB_PATH.match(urlparse(self.path).path)
            j = queue.cancel(m.group(1)) if m else None
            self._send(200, j.to_json()) if j else self._send(404, {"error": "no such job"})

        def do_POST(self):
            if not self._authed():
                return
            if urlparse(self.path).path != "/v1/fake" or not isinstance(queue.printer, FakePrinter):
                return self._send(404, {"error": "not found"})
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
            p = queue.printer
            for k in ("code", "remaining", "offline", "media_type"):
                if k in body:
                    setattr(p, k, body[k])
            self._send(200, self._status())

    return ThreadingHTTPServer((host, port), Handler)
