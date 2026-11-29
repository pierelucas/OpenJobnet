"""Portal-Pfad ohne Camoufox: Fake-Launcher und Fake-Seite aus HTML-Fixtures."""
import os
import re
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from portal import PortalSession, detect, extract_candidates  # noqa: E402


def fixture(name):
    with open(os.path.join(HERE, "testdata", name), encoding="utf-8") as fh:
        return fh.read()


class FakeLocator:
    def __init__(self, page, sel):
        self.page, self.sel = page, sel

    def _matches(self):
        html, sel = self.page.html, self.sel
        if sel.startswith("#"):
            return 1 if re.search(r'id="%s"' % re.escape(sel[1:]), html) else 0
        m = re.fullmatch(r'(\w+)?\[([\w-]+)([*]?)="([^"]+)"\]', sel)
        if m:
            tag, attr, star, val = m.groups()
            pat = r'<%s[^>]*%s="[^"]*%s[^"]*"' % (tag or r"\w+", attr, re.escape(val)) if star else \
                r'<%s[^>]*%s="%s"' % (tag or r"\w+", attr, re.escape(val))
            return len(re.findall(pat, html))
        return 0

    def count(self):
        return self._matches()

    @property
    def first(self):
        return self

    def is_visible(self):
        return self._matches() > 0

    def click(self, timeout=None):
        self.page.clicked.append(self.sel)

    def inner_html(self):
        start = self.page.html.index('id="%s"' % self.sel[1:])
        return self.page.html[start:]


class FakePage:
    def __init__(self, html):
        self.html = html
        self.clicked = []
        self.visited = []

    def locator(self, sel):
        return FakeLocator(self, sel)

    def goto(self, url, **kw):
        self.visited.append(url)

    def wait_for_load_state(self, *a, **kw):
        pass

    def content(self):
        return self.html


class FakeContext:
    def __init__(self, page):
        self.pages = [page]


def make_session(page, closed):
    def launcher(profile_dir, locale, timezone, humanize, proxy):
        assert locale == "de-DE" and timezone == "Europe/Berlin"
        return FakeContext(page), ":42", lambda: closed.append(True)
    return PortalSession(launcher=launcher)


def test_captcha_block_is_needs_human_with_display():
    page = FakePage(fixture("ba_kontakt_captcha.html"))
    closed = []
    s = make_session(page, closed)
    st = s.open("/tmp/p", "https://www.arbeitsagentur.de/jobsuche/jobdetail/x", "de-DE", "Europe/Berlin", True,
                consent_selector='button[data-testid="bahf-cookie-disclaimer-btn-ablehnen"]')
    assert st == {"state": "needs_human", "reason": "captcha", "display": ":42"}
    assert s.status()["state"] == "needs_human"
    # Sicherheitsabfrage: keine Adresse vor der Lösung.
    assert s.contacts("#jobdetails-kontaktdaten-block", "Informationen zur Bewerbung") == []
    # Weiter ohne Lösung bleibt blockiert.
    assert s.continue_()["state"] == "needs_human"
    page.html = fixture("ba_kontakt_solved.html")
    assert s.continue_()["state"] == "working"
    found = s.contacts("#jobdetails-kontaktdaten-block", "Informationen zur Bewerbung")
    emails = [c["email"] for c in found]
    assert emails == ["bewerbung@firma.example", "datenschutz@firma.example"]
    assert found[0]["mailto"] is True
    assert found[0]["context"].startswith("Informationen zur Bewerbung")
    assert "info@firma.example" not in emails  # außerhalb des Kontaktblocks
    assert s.close()["state"] == "closed"
    assert closed == [True]


def test_second_open_is_rejected():
    page = FakePage("<html><body><p>ok</p></body></html>")
    s = make_session(page, [])
    assert s.open("/tmp/p", "https://example.org/", "de-DE", "Europe/Berlin", True)["state"] == "working"
    with pytest.raises(RuntimeError):
        s.open("/tmp/p", "https://example.org/", "de-DE", "Europe/Berlin", True)
    s.close()


def test_login_wall_detected():
    page = FakePage('<form><input type="password" name="pw"></form>')
    assert detect(page, ":1")["reason"] == "login"


def test_launcher_failure_reports_class_only():
    def broken(*a):
        raise ValueError("secret page text")
    s = PortalSession(launcher=broken)
    with pytest.raises(RuntimeError) as exc:
        s.open("/tmp/p", "https://example.org/", "de-DE", "Europe/Berlin", True)
    assert "secret page text" not in str(exc.value)
    assert s.status()["state"] == "closed"


def test_extract_candidates_context_and_limits():
    html = "<p>Bewerbungen bitte an</p><p>Jobs@Firma.example.</p>" + "".join(
        "<span>x%d@firma.example</span>" % i for i in range(40))
    out = extract_candidates(html)
    assert out[0]["email"] == "jobs@firma.example"
    assert "Bewerbungen bitte an" in out[0]["context"]
    assert len(out) == 20
    assert all(len(c["context"]) <= 200 for c in out)


def test_no_page_pdf_and_no_screenshot():
    src = open(os.path.join(HERE, "portal.py"), encoding="utf-8").read()
    assert "page.pdf" not in src
    assert "screenshot(" not in src


def test_provider_login_markers():
    markers = {"login_selectors": ["#loginForm"], "logged_in_selector": "#account-menu",
               "login_url_prefixes": ["https://portal.example/login"]}
    page = FakePage('<div id="account-menu">Konto</div>')
    page.url = "https://portal.example/jobs?x=1"
    assert detect(page, ":1", markers)["state"] == "working"
    # Redirect auf die Login-Adresse
    page.url = "https://portal.example/login?next=%2Fjobs"
    assert detect(page, ":1", markers) == {"state": "needs_human", "reason": "login", "display": ":1"}
    # DOM-Marker des Providers
    page.url = "https://portal.example/jobs"
    page.html = '<div id="loginForm"></div><div id="account-menu"></div>'
    assert detect(page, ":1", markers)["reason"] == "login"
    # Angemeldet-Marker fehlt
    page.html = "<p>Willkommen</p>"
    assert detect(page, ":1", markers)["reason"] == "login"
    # Ohne Marker bleibt die alte Erkennung
    assert detect(page, ":1")["state"] == "working"


def test_login_handover_continue_uses_markers():
    page = FakePage('<form id="loginForm"><input type="password"></form>')
    page.url = "https://portal.example/login"
    s = make_session(page, [])
    markers = {"logged_in_selector": "#account-menu", "login_url_prefixes": ["https://portal.example/login"]}
    st = s.open("/tmp/p", "https://portal.example/login", "de-DE", "Europe/Berlin", True, markers=markers)
    assert st["reason"] == "login"
    # Mensch meldet sich im VNC an: Seite wechselt.
    page.url = "https://portal.example/start"
    page.html = '<div id="account-menu">Konto</div>'
    assert s.continue_()["state"] == "working"
    s.close()


def test_worker_markers_are_sanitised():
    import spamthatjob_worker as w
    m = w._markers({"login_selectors": ["#a", 3, "x" * 400], "logged_in_selector": "#ok",
                    "login_url_prefixes": ["https://p.example/login", "http://insecure/"]})
    assert m == {"login_selectors": ["#a"], "logged_in_selector": "#ok",
                 "login_url_prefixes": ["https://p.example/login"]}
