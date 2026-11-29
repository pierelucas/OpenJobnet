package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

type loginPortal struct{}

func (loginPortal) ID() string { return "arbeitsagentur" }
func (loginPortal) Info() source.Info {
	return source.Info{ID: "arbeitsagentur", Name: "Login-Portal", CanSearch: true, NeedsLogin: true}
}
func (loginPortal) Login() source.LoginSpec {
	return source.LoginSpec{URL: "https://portal.example/login", LoggedInSelector: "#account"}
}
func (loginPortal) ParseQuery(string) (source.Query, error) { return source.Query{}, nil }
func (loginPortal) Search(context.Context, source.Query, int) ([]source.Listing, bool, error) {
	return nil, true, nil
}
func (loginPortal) Enrich(context.Context, store.Job) (source.Detail, error) {
	return source.Detail{}, source.ErrLoginRequired
}
func (loginPortal) DetailPage(store.Job) source.PageSpec                     { return source.PageSpec{} }
func (loginPortal) ContactsFromPage([]source.PageCandidate) []source.Contact { return nil }

type fakeLoginBrowser struct{ loggedIn bool }

func (b *fakeLoginBrowser) PortalOpen(context.Context, worker.PortalOpenRequest) (worker.PortalStatus, error) {
	if b.loggedIn {
		return worker.PortalStatus{State: "working"}, nil
	}
	return worker.PortalStatus{State: "needs_human", Reason: "login", Display: ":5"}, nil
}
func (b *fakeLoginBrowser) PortalContinue(context.Context) (worker.PortalStatus, error) {
	return b.PortalOpen(context.Background(), worker.PortalOpenRequest{})
}
func (b *fakeLoginBrowser) PortalContacts(context.Context, string, string) ([]worker.PageCandidate, error) {
	return nil, nil
}
func (b *fakeLoginBrowser) PortalClose(context.Context) error { return nil }

type fakeHandover struct{ on bool }

func (h *fakeHandover) Start(int64, string, string) error { h.on = true; return nil }
func (h *fakeHandover) Stop()                             { h.on = false }
func (h *fakeHandover) Active() (int64, string, string, bool) {
	return 0, "login", "127.0.0.1:1", h.on
}

func bearerDo(t *testing.T, method, u, body string) *http.Response {
	t.Helper()
	req, _ := http.NewRequest(method, u, strings.NewReader(body))
	req.Header.Set("Authorization", "Bearer t0ken")
	req.Header.Set("Content-Type", "application/json")
	resp, err := noRedirect().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	return resp
}

func TestPortalLoginHandoverFlow(t *testing.T) {
	api, srv := newTestAPI(t)
	ctx := context.Background()
	br := &fakeLoginBrowser{}
	hand := &fakeHandover{}
	api.App.Sources = source.NewRegistry(loginPortal{})
	api.App.Browser, api.App.Handover = br, hand
	bp, err := api.App.CreateBrowserProfile(ctx, store.BrowserProfile{Name: "Haupt", Locale: "de-DE", Timezone: "Europe/Berlin"})
	if err != nil {
		t.Fatal(err)
	}
	secretsBefore, _ := os.ReadFile(api.App.SecretsPath)

	// Bearer: darf lesen, aber keinen Login starten oder prüfen.
	resp := bearerDo(t, http.MethodGet, srv.URL+"/api/portals/sessions", "")
	var ls struct {
		Sessions []store.PortalSession `json:"sessions"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&ls)
	resp.Body.Close()
	if resp.StatusCode != 200 || len(ls.Sessions) != 1 || ls.Sessions[0].State != "unknown" {
		t.Fatalf("bearer status = %d %+v", resp.StatusCode, ls)
	}
	for _, u := range []string{"/api/portals/arbeitsagentur/login", "/api/portals/arbeitsagentur/sessions/1/check"} {
		resp := bearerDo(t, http.MethodPost, srv.URL+u, `{"browser_profile_id":1}`)
		resp.Body.Close()
		if resp.StatusCode != http.StatusForbidden {
			t.Fatalf("bearer %s = %d", u, resp.StatusCode)
		}
	}
	// UI-Formular mit Bearer und ohne Sitzung: 401.
	resp = bearerDo(t, http.MethodPost, srv.URL+"/portals/arbeitsagentur/login", "")
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("bearer ui form = %d", resp.StatusCode)
	}

	// Abgelaufen: Banner auf jeder Seite.
	if _, err := api.App.Store.SetPortalSession(ctx, "arbeitsagentur", bp, "expired", "http", "daemon"); err != nil {
		t.Fatal(err)
	}
	c := cookieClient(t, srv.URL)
	page, _ := c.Get(srv.URL + "/jobs")
	body := readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, `id="login-banner"`) || !strings.Contains(body, "Anmeldung abgelaufen") {
		t.Fatal("no login banner on /jobs")
	}
	page, _ = c.Get(srv.URL + "/portals")
	body = readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, "abgelaufen") || !strings.Contains(body, `action="/portals/arbeitsagentur/login"`) {
		t.Fatal("portals page lacks session row")
	}

	// Ein-Klick-Login → Handover.
	form := url.Values{"browser_profile_id": {strconv.FormatInt(bp, 10)}}
	r, err := c.PostForm(srv.URL+"/portals/arbeitsagentur/login", form)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if r.StatusCode != http.StatusSeeOther || r.Header.Get("Location") != "/handover/0" || !hand.on {
		t.Fatalf("start = %d %s hand=%t", r.StatusCode, r.Header.Get("Location"), hand.on)
	}
	// Bearer kann den Login-Handover nicht abschließen.
	resp = bearerDo(t, http.MethodPost, srv.URL+"/api/handover/0/continue", "{}")
	resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("bearer continue = %d", resp.StatusCode)
	}
	// „fertig“ ohne Anmeldung bleibt im Handover.
	r, _ = c.PostForm(srv.URL+"/handover/0/continue", url.Values{})
	r.Body.Close()
	if !strings.HasPrefix(r.Header.Get("Location"), "/handover/0?") {
		t.Fatalf("still blocked = %s", r.Header.Get("Location"))
	}
	br.loggedIn = true
	r, _ = c.PostForm(srv.URL+"/handover/0/continue", url.Values{})
	r.Body.Close()
	if !strings.HasPrefix(r.Header.Get("Location"), "/portals?") || strings.Contains(r.Header.Get("Location"), "kind=error") {
		t.Fatalf("done = %s", r.Header.Get("Location"))
	}
	ps, _ := api.App.Store.PortalSession(ctx, "arbeitsagentur", bp)
	if ps.State != "logged_in" || hand.on {
		t.Fatalf("after login = %+v hand=%t", ps, hand.on)
	}
	// Keine Zugangsdaten gespeichert.
	secretsAfter, _ := os.ReadFile(api.App.SecretsPath)
	if string(secretsBefore) != string(secretsAfter) {
		t.Fatal("secrets.json changed by a login")
	}
}

func TestPortalsPageWithoutLoginPortals(t *testing.T) {
	api, srv := newTestAPI(t)
	api.App.Sources = source.NewRegistry()
	c := cookieClient(t, srv.URL)
	page, _ := c.Get(srv.URL + "/portals")
	body := readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, "Kein Portal braucht eine Anmeldung") || strings.Contains(body, `id="login-banner"`) {
		t.Fatal("unexpected portals page")
	}
}
