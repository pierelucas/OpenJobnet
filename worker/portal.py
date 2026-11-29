"""Portal-Sitzung mit Camoufox. Nur ein Profil, nur ein Browser.

Captcha und Login werden erkannt und an den Menschen übergeben. Es gibt
keinen Löser, kein OCR und keinen Klick auf Verdacht. Erlaubt sind nur die
Schritte aus ARCHITECTURE §9.2: Seite öffnen, Cookie-Hinweis ablehnen, Text
lesen, Bewerbungsadresse entnehmen.

An den Daemon gehen nur Statuszeilen und Adress-Kandidaten mit kurzem
Kontext, nie Seiteninhalt, Cookies oder Screenshots (§9.1).
"""
import queue
import re
import threading
from html.parser import HTMLParser

LOGIN_SELECTORS = ['input[type="password"]']
CAPTCHA_SELECTORS = [
    "#captchaForm",
    'iframe[src*="captcha"]',
    'iframe[src*="recaptcha"]',
    'iframe[src*="hcaptcha"]',
    '[class*="captcha"]',
    '[id*="captcha"]',
]

EMAIL_RE = re.compile(r"[A-Za-z0-9._%+\-]+@[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.[A-Za-z]{2,24}")
CONTEXT_CHARS = 200
MAX_CANDIDATES = 20


def _visible(page, sel):
    loc = page.locator(sel)
    return loc.count() > 0 and loc.first.is_visible()


def _login_url(page, prefixes):
    """True, wenn die aktuelle Adresse (ohne Query) mit einem Login-Präfix beginnt."""
    if not prefixes:
        return False
    url = getattr(page, "url", "")
    if not isinstance(url, str):
        return False
    url = url.split("#", 1)[0].split("?", 1)[0].lower()
    return any(p and url.startswith(p.lower()) for p in prefixes)


def detect(page, display=None, markers=None):
    """Statuszeile für die aktuelle Seite. Wirft nie.

    markers kommen vom Provider (LoginSpec): login_selectors,
    logged_in_selector, login_url_prefixes. Mit logged_in_selector gilt eine
    Seite nur als angemeldet, wenn dieser Marker sichtbar ist.
    """
    if page is None:
        return {"state": "idle", "reason": None, "display": display}
    markers = markers or {}
    login = LOGIN_SELECTORS + list(markers.get("login_selectors") or [])
    try:
        if _login_url(page, markers.get("login_url_prefixes")):
            return {"state": "needs_human", "reason": "login", "display": display}
        for sel in login:
            if _visible(page, sel):
                return {"state": "needs_human", "reason": "login", "display": display}
        for sel in CAPTCHA_SELECTORS:
            if _visible(page, sel):
                return {"state": "needs_human", "reason": "captcha", "display": display}
        marker = markers.get("logged_in_selector")
        if marker and not _visible(page, marker):
            return {"state": "needs_human", "reason": "login", "display": display}
    except Exception:  # noqa: BLE001
        return {"state": "needs_human", "reason": "unknown", "display": display}
    return {"state": "working", "reason": None, "display": display}


class _TextCollector(HTMLParser):
    """Sammelt sichtbaren Text und mailto-Ziele in Dokumentreihenfolge."""

    SKIP = {"script", "style", "noscript", "template"}
    BLOCK = {"p", "div", "li", "br", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "section", "dd", "dt"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []  # Liste aus ("text", str) und ("mailto", str)
        self._skip = 0

    def handle_starttag(self, tag, attrs):
        if tag in self.SKIP:
            self._skip += 1
            return
        if tag in self.BLOCK:
            self.parts.append(("text", "\n"))
        if tag == "a":
            href = dict(attrs).get("href") or ""
            if href.lower().startswith("mailto:"):
                addr = href[7:].split("?", 1)[0].strip()
                self.parts.append(("mailto", addr))

    def handle_endtag(self, tag):
        if tag in self.SKIP and self._skip:
            self._skip -= 1
        elif tag in self.BLOCK:
            self.parts.append(("text", "\n"))

    def handle_data(self, data):
        if not self._skip:
            self.parts.append(("text", data))


def _squash(text):
    text = re.sub(r"[ \t\u00a0]+", " ", text)
    return re.sub(r"\s*\n\s*", "\n", text).strip()


def extract_candidates(html, heading=""):
    """Adressen aus einem HTML-Ausschnitt mit bis zu 200 Zeichen Kontext davor.

    Der Kontext dient nur der Einordnung im Daemon (Bewerbungskontakt ja/nein).
    """
    collector = _TextCollector()
    collector.feed(html or "")
    collector.close()
    text = ""
    marks = []  # (position im Text, adresse, mailto)
    for kind, value in collector.parts:
        if kind == "mailto":
            marks.append((len(text), value, True))
        else:
            text += value
    for m in EMAIL_RE.finditer(text):
        marks.append((m.start(), m.group(0), False))
    marks.sort(key=lambda x: x[0])
    out, seen = [], {}
    for pos, addr, mailto in marks:
        addr = addr.strip().lower().rstrip(".")
        if not EMAIL_RE.fullmatch(addr):
            continue
        context = _squash(text[max(0, pos - CONTEXT_CHARS):pos])
        if heading:
            context = heading + "\n" + context
        if addr in seen:
            if mailto:
                out[seen[addr]]["mailto"] = True
            continue
        seen[addr] = len(out)
        out.append({"email": addr, "context": context, "mailto": mailto})
        if len(out) >= MAX_CANDIDATES:
            break
    return out


def _default_launcher(profile_dir, locale, timezone, humanize, proxy):
    """Startet Camoufox auf einem eigenen virtuellen Display.

    Gleichwertig zu headless="virtual" (camoufox 0.5.9: start_virtual_display),
    aber der Worker kennt so die Display-Nummer und kann sie dem Daemon für
    x11vnc melden. Mit headless="virtual" steht DISPLAY nur in der Umgebung
    des Browsers, nicht im Worker.
    """
    from camoufox.sync_api import Camoufox
    from camoufox.virtdisplay import VirtualDisplay

    vd = VirtualDisplay()
    display = vd.get()
    kwargs = dict(
        persistent_context=True,
        user_data_dir=profile_dir,
        headless=False,
        virtual_display=display,
        locale=locale or "de-DE",
        timezone=timezone or "Europe/Berlin",
        humanize=bool(humanize),
    )
    if proxy:
        kwargs["proxy"] = proxy
    manager = Camoufox(**kwargs)
    try:
        context = manager.__enter__()
    except BaseException:
        vd.kill()
        raise

    def close():
        try:
            manager.__exit__(None, None, None)
        finally:
            vd.kill()

    return context, display, close


class PortalSession:
    """Eine Browser-Sitzung in einem eigenen Thread (Playwright sync API)."""

    def __init__(self, launcher=None):
        self._launcher = launcher or _default_launcher
        self._q = queue.Queue()
        self._lock = threading.Lock()
        self._status = {"state": "idle", "reason": None, "display": None}
        self._thread = None

    def _ensure_thread(self):
        with self._lock:
            if self._thread is None or not self._thread.is_alive():
                self._thread = threading.Thread(target=self._run, daemon=True)
                self._thread.start()

    def _call(self, cmd, timeout=120, **args):
        self._ensure_thread()
        result = queue.Queue(maxsize=1)
        self._q.put((cmd, args, result))
        out = result.get(timeout=timeout)
        if isinstance(out, BaseException):
            raise out
        return out

    def open(self, profile_dir, url, locale, timezone, humanize, proxy=None, consent_selector=None, markers=None):
        return self._call("open", profile_dir=profile_dir, url=url, locale=locale, timezone=timezone,
                          humanize=humanize, proxy=proxy, consent_selector=consent_selector, markers=markers)

    def status(self):
        return dict(self._status)

    def continue_(self):
        return self._call("continue")

    def contacts(self, selector=None, heading=""):
        return self._call("contacts", selector=selector, heading=heading)

    def close(self):
        if self._thread is None or not self._thread.is_alive():
            self._status = {"state": "closed", "reason": None, "display": None}
            return self._status
        return self._call("close", timeout=30)

    def _run(self):
        context = None
        display = None
        closer = None
        page = None
        markers = None
        while True:
            cmd, args, result = self._q.get()
            try:
                if cmd == "open":
                    if context is not None:
                        raise RuntimeError("session already open")
                    context, display, closer = self._launcher(
                        args["profile_dir"], args.get("locale"), args.get("timezone"),
                        args.get("humanize", True), args.get("proxy"))
                    page = context.pages[0] if context.pages else context.new_page()
                    page.goto(args["url"], wait_until="domcontentloaded", timeout=60000)
                    sel = args.get("consent_selector")
                    if sel:
                        try:
                            if _visible(page, sel):
                                page.locator(sel).first.click(timeout=5000)
                        except Exception:  # noqa: BLE001
                            pass
                    try:
                        page.wait_for_load_state("networkidle", timeout=15000)
                    except Exception:  # noqa: BLE001
                        pass
                    markers = args.get("markers")
                    self._status = detect(page, display, markers)
                    result.put(dict(self._status))
                elif cmd == "continue":
                    self._status = detect(page, display, markers) if page is not None else {
                        "state": "closed", "reason": None, "display": None}
                    result.put(dict(self._status))
                elif cmd == "contacts":
                    if page is None:
                        raise RuntimeError("no session")
                    sel = args.get("selector")
                    html = ""
                    if sel and page.locator(sel).count() > 0:
                        html = page.locator(sel).first.inner_html()
                    else:
                        html = page.content()
                    result.put(extract_candidates(html, args.get("heading") or ""))
                elif cmd == "close":
                    if closer is not None:
                        closer()
                    context = closer = page = display = markers = None
                    self._status = {"state": "closed", "reason": None, "display": None}
                    result.put(dict(self._status))
                    return
                else:
                    raise RuntimeError("unknown command")
            except Exception as exc:  # noqa: BLE001
                # Kein Seiteninhalt in die Meldung, nur die Fehlerklasse.
                if cmd == "open" and closer is not None:
                    try:
                        closer()
                    except Exception:  # noqa: BLE001
                        pass
                    context = closer = page = display = None
                if cmd in ("open", "continue"):
                    self._status = {"state": "needs_human" if context else "closed", "reason": "unknown",
                                    "display": display, "error": type(exc).__name__}
                result.put(RuntimeError(type(exc).__name__))
