#!/usr/bin/env python3
"""HTTP-Rumpf des Workers. Kein Datenbankzugriff, kein Camoufox in dieser Stufe."""
import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from print import PrintError, render_pdf  # noqa: E402

TOKEN = os.environ.get("STJ_WORKER_TOKEN", "")
ADDR = os.environ.get("STJ_WORKER_ADDR", "127.0.0.1:0")


class Handler(BaseHTTPRequestHandler):
    server_version = "spamthatjob-worker/0.1"

    def log_message(self, fmt, *args):
        # Keine Pfade, keine HTML-Inhalte, nur Status und Route.
        sys.stderr.write("worker: " + fmt % args + "\n")
        sys.stderr.flush()

    def _send(self, status, payload):
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self):
        if not TOKEN:
            return False
        header = self.headers.get("Authorization", "")
        return header == "Bearer " + TOKEN

    def do_GET(self):
        if not self._authorized():
            return self._send(401, {"error": "unauthorized"})
        if self.path == "/health":
            return self._send(200, {"ok": True})
        return self._send(404, {"error": "not_found"})

    def do_POST(self):
        if not self._authorized():
            return self._send(401, {"error": "unauthorized"})

        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > 1_000_000:
            return self._send(400, {"error": "bad_body"})
        try:
            payload = json.loads(self.rfile.read(length))
        except json.JSONDecodeError:
            return self._send(400, {"error": "bad_json"})

        if self.path != "/render":
            return self._send(404, {"error": "not_found"})

        try:
            render_pdf(
                html_path=payload["html_path"],
                pdf_path=payload["pdf_path"],
                fonts_dir=payload["fonts_dir"],
            )
        except KeyError:
            return self._send(400, {"error": "missing_field"})
        except PrintError as exc:
            return self._send(400, {"error": "print_rejected", "message": str(exc)})
        except Exception as exc:  # noqa: BLE001
            return self._send(500, {"error": "print_failed", "message": str(exc)})
        return self._send(200, {"ok": True})


def main():
    if not TOKEN:
        print("STJ_WORKER_TOKEN fehlt", file=sys.stderr)
        return 2
    host, port = ADDR.rsplit(":", 1)
    server = ThreadingHTTPServer((host, int(port)), Handler)
    url = "http://%s:%d" % (host, server.server_port)
    # Einmalig, danach Log. Der Daemon liest genau diese Zeile.
    sys.stdout.write("READY %s\n" % url)
    sys.stdout.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
