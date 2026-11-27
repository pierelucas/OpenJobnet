"""Worker: Druck und Portal. Ein Prozess, ein Profil, eine Sperre."""
import fcntl
import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from portal import PortalSession  # noqa: E402
from print import PrintError, render_pdf  # noqa: E402

TOKEN = os.environ.get("STJ_WORKER_TOKEN", "")
ADDR = os.environ.get("STJ_WORKER_ADDR", "127.0.0.1:0")
SESSION = PortalSession()
LOCK = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    server_version = "spamthatjob-worker/0.1"

    def log_message(self, fmt, *args):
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
        return bool(TOKEN) and self.headers.get("Authorization", "") == "Bearer " + TOKEN

    def _body(self):
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > 1_000_000:
            return None
        try:
            return json.loads(self.rfile.read(length))
        except json.JSONDecodeError:
            return None

    def do_GET(self):
        if not self._authorized():
            return self._send(401, {"error": "unauthorized"})
        if self.path == "/health":
            return self._send(200, {"ok": True})
        if self.path == "/portal/status":
            return self._send(200, SESSION.status())
        return self._send(404, {"error": "not_found"})

    def do_POST(self):
        if not self._authorized():
            return self._send(401, {"error": "unauthorized"})
        payload = self._body()
        if payload is None:
            return self._send(400, {"error": "bad_body"})

        if self.path == "/render":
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

        if self.path == "/portal/open":
            profile_dir = payload.get("profile_dir")
            if not profile_dir:
                return self._send(400, {"error": "profile_missing"})
            os.makedirs(profile_dir, exist_ok=True)
            # Ein Profil, ein Browser. Ein zweiter Aufruf wird abgewiesen.
            if not LOCK.acquire(blocking=False):
                return self._send(409, {"error": "busy"})
            try:
                lock_file = open(os.path.join(profile_dir, ".lock"), "w")
                fcntl.flock(lock_file, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError:
                LOCK.release()
                return self._send(409, {"error": "profile_locked"})
            try:
                status = SESSION.open(
                    profile_dir=profile_dir,
                    url=payload["url"],
                    locale=payload.get("locale"),
                    timezone=payload.get("timezone"),
                    humanize=payload.get("humanize", True),
                    proxy=payload.get("proxy"),
                )
            except Exception as exc:  # noqa: BLE001
                LOCK.release()
                return self._send(500, {"error": "portal_failed", "message": str(exc)})
            return self._send(200, status)

        if self.path == "/portal/continue":
            try:
                status = SESSION.continue_()
            except Exception as exc:  # noqa: BLE001
                return self._send(500, {"error": "portal_failed", "message": str(exc)})
            if status.get("state") != "needs_human":
                try:
                    SESSION.close()
                except Exception:
                    pass
                try:
                    LOCK.release()
                except RuntimeError:
                    pass
            return self._send(200, status)

        return self._send(404, {"error": "not_found"})


def main():
    if not TOKEN:
        print("STJ_WORKER_TOKEN fehlt", file=sys.stderr)
        return 2
    host, port = ADDR.rsplit(":", 1)
    server = ThreadingHTTPServer((host, int(port)), Handler)
    url = "http://%s:%d" % (host, server.server_port)
    sys.stdout.write("READY %s\n" % url)
    sys.stdout.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        SESSION.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
