package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func sessionDo(t *testing.T, c *http.Client, method, u, body string) *http.Response {
	t.Helper()
	req, _ := http.NewRequest(method, u, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	return resp
}

// API- und UI-Weg (§4.1): ausgeschaltet heißt kein Laufstart, kein
// Fortsetzen, keine Anreicherung. Schalten nur aus der UI-Sitzung.
func TestDisabledPortalAPIAndUI(t *testing.T) {
	api, srv := newTestAPI(t)
	ctx := context.Background()
	st := api.App.Store
	api.App.Sources = source.NewRegistry(loginPortal{})
	profile, err := st.CreateSearchProfile(ctx, "arbeitsagentur", "p", `{}`)
	if err != nil {
		t.Fatal(err)
	}
	c := cookieClient(t, srv.URL)

	// Bearer darf nicht schalten.
	resp := bearerDo(t, http.MethodPut, srv.URL+"/api/portals/arbeitsagentur", `{"enabled":false}`)
	resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("bearer toggle = %d", resp.StatusCode)
	}
	// UI-Sitzung per API: aus.
	resp = sessionDo(t, c, http.MethodPut, srv.URL+"/api/portals/arbeitsagentur", `{"enabled":false}`)
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("session toggle = %d", resp.StatusCode)
	}
	if on, _ := st.PortalEnabled(ctx, "arbeitsagentur"); on {
		t.Fatal("still enabled")
	}
	resp = sessionDo(t, c, http.MethodPut, srv.URL+"/api/portals/nope", `{"enabled":false}`)
	resp.Body.Close()
	if resp.StatusCode != http.StatusNotFound {
		t.Fatalf("unknown portal = %d", resp.StatusCode)
	}

	// API: Laufstart 409 portal_disabled mit klarer Meldung.
	resp = bearerDo(t, http.MethodPost, srv.URL+"/api/runs", `{"search_profile_id":`+strconv.FormatInt(profile, 10)+`,"mode":"search"}`)
	var e struct {
		Error string `json:"error"`
	}
	raw := readBody(t, resp)
	resp.Body.Close()
	_ = json.Unmarshal([]byte(raw), &e)
	if resp.StatusCode != http.StatusConflict || e.Error != "portal_disabled" || !strings.Contains(raw, "ausgeschaltet") {
		t.Fatalf("api run = %d %s", resp.StatusCode, raw)
	}
	if _, ok, _ := st.ActiveRun(ctx); ok {
		t.Fatal("run created")
	}

	// API: Fortsetzen eines pausierten Laufs verweigert.
	runID, err := st.CreateRun(ctx, "arbeitsagentur", profile, "search", 0, 0)
	if err != nil {
		t.Fatal(err)
	}
	if err := st.Transition(ctx, "run", runID, "running", "paused", "test", "user", ""); err != nil {
		t.Fatal(err)
	}
	resp = bearerDo(t, http.MethodPost, srv.URL+"/api/runs/"+strconv.FormatInt(runID, 10)+"/resume", "")
	raw = readBody(t, resp)
	resp.Body.Close()
	if resp.StatusCode != http.StatusConflict || !strings.Contains(raw, "ausgeschaltet") {
		t.Fatalf("api resume = %d %s", resp.StatusCode, raw)
	}
	if run, _ := st.Run(ctx, runID); run.Status != "paused" {
		t.Fatalf("run = %s", run.Status)
	}

	// API: Anreicherung liefert den Fehler je Stelle.
	jobID, _, err := st.UpsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "e1", Title: "T", Status: "found"})
	if err != nil {
		t.Fatal(err)
	}
	resp = bearerDo(t, http.MethodPost, srv.URL+"/api/jobs/enrich", `{"ids":[`+strconv.FormatInt(jobID, 10)+`]}`)
	raw = readBody(t, resp)
	resp.Body.Close()
	if !strings.Contains(raw, "ausgeschaltet") {
		t.Fatalf("api enrich = %d %s", resp.StatusCode, raw)
	}

	// UI: Laufstart mit Meldung, Fortsetzen mit Meldung.
	r, err := c.PostForm(srv.URL+"/runs", url.Values{"search_profile_id": {strconv.FormatInt(profile, 10)}, "mode": {"search"}})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if loc := r.Header.Get("Location"); !strings.Contains(loc, "kind=error") || !strings.Contains(loc, "ausgeschaltet") {
		t.Fatalf("ui run = %s", loc)
	}
	r, err = c.PostForm(srv.URL+"/runs/"+strconv.FormatInt(runID, 10)+"/resume", url.Values{})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if loc := r.Header.Get("Location"); !strings.Contains(loc, "kind=error") || !strings.Contains(loc, "ausgeschaltet") {
		t.Fatalf("ui resume = %s", loc)
	}

	// UI: /portals zeigt „Einschalten“; Bearer kann das Formular nicht nutzen.
	page, _ := c.Get(srv.URL + "/portals")
	body := readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, `action="/portals/arbeitsagentur/enabled"`) || !strings.Contains(body, "Einschalten") {
		t.Fatal("portals page lacks toggle")
	}
	page, _ = c.Get(srv.URL + "/")
	body = readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, "(Portal aus)") {
		t.Fatal("dashboard does not mark profile of disabled portal")
	}
	resp = bearerDo(t, http.MethodPost, srv.URL+"/portals/arbeitsagentur/enabled", "")
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("bearer ui toggle = %d", resp.StatusCode)
	}
	r, err = c.PostForm(srv.URL+"/portals/arbeitsagentur/enabled", url.Values{"enabled": {"1"}})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if on, _ := st.PortalEnabled(ctx, "arbeitsagentur"); !on || !strings.Contains(r.Header.Get("Location"), "kind=success") {
		t.Fatalf("ui enable = %t %s", on, r.Header.Get("Location"))
	}
	// Wieder an: Fortsetzen geht.
	resp = bearerDo(t, http.MethodPost, srv.URL+"/api/runs/"+strconv.FormatInt(runID, 10)+"/resume", "")
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("resume after enable = %d", resp.StatusCode)
	}
}
