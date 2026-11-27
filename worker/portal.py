"""Portal-Sitzung mit Camoufox. Nur ein Profil, nur ein Browser.

Captcha und Login werden erkannt und an den Menschen übergeben. Es gibt
keinen Löser, kein OCR und keinen Klick auf Verdacht.
"""
import os
import queue
import threading

LOGIN_SELECTORS = ['input[type="password"]']
CAPTCHA_SELECTORS = [
    'iframe[src*="captcha"]',
    'iframe[src*="recaptcha"]',
    'iframe[src*="hcaptcha"]',
    '[class*="captcha"]',
    '[id*="captcha"]',
]


def detect(page):
    if page is None:
        return {"state": "idle", "reason": None, "display": os.environ.get("DISPLAY")}
    try:
        for sel in LOGIN_SELECTORS:
            if page.locator(sel).count() > 0 and page.locator(sel).first.is_visible():
                return {"state": "needs_human", "reason": "login", "display": os.environ.get("DISPLAY")}
        for sel in CAPTCHA_SELECTORS:
            if page.locator(sel).count() > 0 and page.locator(sel).first.is_visible():
                return {"state": "needs_human", "reason": "captcha", "display": os.environ.get("DISPLAY")}
    except Exception:
        return {"state": "needs_human", "reason": "unknown", "display": os.environ.get("DISPLAY")}
    return {"state": "working", "reason": None, "display": os.environ.get("DISPLAY")}


class PortalSession:
    def __init__(self):
        self._q = queue.Queue()
        self._lock = threading.Lock()
        self._status = {"state": "idle", "reason": None, "display": None}
        self._thread = None

    def start(self):
        with self._lock:
            if self._thread is None or not self._thread.is_alive():
                self._thread = threading.Thread(target=self._run, daemon=True)
                self._thread.start()

    def _call(self, cmd, **args):
        self.start()
        result = queue.Queue(maxsize=1)
        self._q.put((cmd, args, result))
        return result.get(timeout=120)

    def open(self, profile_dir, url, locale, timezone, humanize, proxy=None):
        return self._call("open", profile_dir=profile_dir, url=url, locale=locale,
                          timezone=timezone, humanize=humanize, proxy=proxy)

    def status(self):
        if self._thread is None:
            return {"state": "idle", "reason": None, "display": None}
        return self._status

    def continue_(self):
        return self._call("continue")

    def close(self):
        if self._thread is None:
            return
        try:
            self._call("close")
        except Exception:
            pass
        self._thread = None

    def _run(self):
        from camoufox.sync_api import Camoufox

        browser = None
        try:
            while True:
                cmd, args, result = self._q.get()
                if cmd == "open":
                    if browser is None:
                        kwargs = dict(
                            persistent_context=True,
                            user_data_dir=args["profile_dir"],
                            headless="virtual",
                            locale=args.get("locale") or "de-DE",
                            timezone=args.get("timezone") or "Europe/Berlin",
                            humanize=bool(args.get("humanize", True)),
                        )
                    if args.get("proxy"):
                        kwargs["proxy"] = args["proxy"]
                    browser = Camoufox(**kwargs).__enter__()
                    page = browser.pages[0] if browser.pages else browser.new_page()
                    page.goto(args["url"], wait_until="domcontentloaded", timeout=60000)
                    self._status = detect(page)
                    result.put(self._status)
                elif cmd == "status":
                    result.put(self._status)
                elif cmd == "continue":
                    page = browser.pages[0] if browser and browser.pages else None
                    self._status = detect(page)
                    result.put(self._status)
                elif cmd == "close":
                    if browser is not None:
                        browser.__exit__(None, None, None)
                        browser = None
                    self._status = {"state": "closed", "reason": None, "display": None}
                    result.put(self._status)
                    return
        except Exception as exc:  # noqa: BLE001
            self._status = {"state": "needs_human", "reason": "unknown", "error": str(exc),
                            "display": os.environ.get("DISPLAY")}
            while True:
                try:
                    _, _, result = self._q.get_nowait()
                    result.put(self._status)
                except queue.Empty:
                    break
