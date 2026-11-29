"""Worker: Druck und Portal. Ein Prozess, ein Profil, eine Sperre."""
import fcntl
import hmac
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


PROFILE_LOCK = {"file": None}


def acquire_profile(profile_dir):
    """Ein Browser pro Worker (LOCK) und flock auf {profile}/.lock.

    Der Dateigriff bleibt offen, solange die Sitzung läuft. Wird er
    geschlossen, fällt die Sperre.
    """
    if not LOCK.acquire(blocking=False):
        return "busy"
    try:
        os.makedirs(profile_dir, mode=0o700, exist_ok=True)
        fh = open(os.path.join(profile_dir, ".lock"), "w")
        try:
            fcntl.flock(fh, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            fh.close()
            raise
    except OSError:
        LOCK.release()
        return "profile_locked"
    PROFILE_LOCK["file"] = fh
    return None


def release_profile():
    fh = PROFILE_LOCK["file"]
    PROFILE_LOCK["file"] = None
    if fh is not None:
        try:
            fcntl.flock(fh, fcntl.LOCK_UN)
        finally:
            fh.close()
    try:
        LOCK.release()
    except RuntimeError:
        pass


def _markers(payload):
    """Login-Marker des Providers; nur Selektoren und URL-Präfixe, kein Inhalt."""
    def strs(v, limit=20):
        return [x for x in (v or []) if isinstance(x, str) and 0 < len(x) <= 300][:limit]
    lis = payload.get("logged_in_selector")
    return {
        "login_selectors": strs(payload.get("login_selectors")),
        "logged_in_selector": lis if isinstance(lis, str) and len(lis) <= 300 else None,
        "login_url_prefixes": [p for p in strs(payload.get("login_url_prefixes")) if p.startswith("https://")],
    }


def close_session():
    try:
        status = SESSION.close()
    except Exception:  # noqa: BLE001
        status = {"state": "closed", "reason": None, "display": None}
    if PROFILE_LOCK["file"] is not None:
        release_profile()
    return status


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
        return bool(TOKEN) and hmac.compare_digest(self.headers.get("Authorization", ""), "Bearer " + TOKEN)

    def _body(self):
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > 1_000_000:
            return None
        try:
            return json.loads(self.rfile.read(length))
        except json.JSONDecodeError:
            return None

    def _portal_open(self, payload):
        profile_dir = payload.get("profile_dir")
        url = payload.get("url") or ""
        if not profile_dir:
            return self._send(400, {"error": "profile_missing"})
        if not url.startswith("https://"):
            return self._send(400, {"error": "url_rejected"})
        err = acquire_profile(profile_dir)
        if err:
            return self._send(409, {"error": err})
        try:
            status = SESSION.open(
                profile_dir=profile_dir,
                url=url,
                locale=payload.get("locale"),
                timezone=payload.get("timezone"),
                humanize=payload.get("humanize", True),
                proxy=payload.get("proxy"),
                consent_selector=payload.get("consent_selector"),
                markers=_markers(payload),
            )
        except Exception as exc:  # noqa: BLE001
            close_session()
            return self._send(500, {"error": "portal_failed", "message": type(exc).__name__})
        return self._send(200, status)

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
            return self._portal_open(payload)
        if self.path == "/portal/continue":
            try:
                status = SESSION.continue_()
            except Exception as exc:  # noqa: BLE001
                return self._send(500, {"error": "portal_failed", "message": type(exc).__name__})
            return self._send(200, status)
        if self.path == "/portal/contacts":
            try:
                found = SESSION.contacts(selector=payload.get("selector"), heading=payload.get("heading") or "")
            except Exception as exc:  # noqa: BLE001
                return self._send(409, {"error": "no_session", "message": type(exc).__name__})
            return self._send(200, {"candidates": found})
        if self.path == "/portal/close":
            status = close_session()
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
        close_session()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
