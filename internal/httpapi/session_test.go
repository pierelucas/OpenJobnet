package httpapi

import (
	"net/http"
	"net/url"
	"strings"
	"testing"
	"time"
)

func loginStatus(t *testing.T, srvURL, token string) (*http.Response, *http.Cookie) {
	t.Helper()
	resp, err := noRedirect().PostForm(srvURL+"/login", url.Values{"token": {token}})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { resp.Body.Close() })
	for _, c := range resp.Cookies() {
		if c.Name == uiCookie && c.Value != "" {
			return resp, c
		}
	}
	return resp, nil
}

func doWith(t *testing.T, method, u, body string, cookie *http.Cookie, bearer string) int {
	t.Helper()
	req, _ := http.NewRequest(method, u, strings.NewReader(body))
	if body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	if cookie != nil {
		req.AddCookie(cookie)
	}
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	resp, err := noRedirect().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	return resp.StatusCode
}

func TestLoginNeedsUITokenNotBearer(t *testing.T) {
	_, srv := newTestAPI(t)
	resp, c := loginStatus(t, srv.URL, "t0ken")
	if resp.StatusCode != http.StatusUnauthorized || c != nil {
		t.Fatalf("login with bearer = %d, cookie %v", resp.StatusCode, c)
	}
	if b := readBody(t, resp); !strings.Contains(b, "MCP-Token") || strings.Contains(b, "t0ken") || strings.Contains(b, testUIToken) {
		t.Fatal("login error must explain without echoing a token")
	}
	resp, c = loginStatus(t, srv.URL, testUIToken)
	if resp.StatusCode != http.StatusSeeOther || c == nil {
		t.Fatalf("login with UI token = %d", resp.StatusCode)
	}
	if c.Value == "t0ken" || c.Value == testUIToken || len(c.Value) != 64 {
		t.Fatal("cookie must be a random session id, not a token")
	}
	if !c.HttpOnly || c.SameSite != http.SameSiteStrictMode {
		t.Fatalf("cookie flags = %+v", c)
	}
}

func TestBearerAsCookieIsRejected(t *testing.T) {
	_, srv := newTestAPI(t)
	for _, name := range []string{"stj_session", uiCookie} {
		for _, val := range []string{"t0ken", testUIToken} {
			ck := &http.Cookie{Name: name, Value: val}
			if code := doWith(t, http.MethodGet, srv.URL+"/", "", ck, ""); code != http.StatusSeeOther {
				t.Errorf("UI with cookie %s=%s… = %d", name, val[:3], code)
			}
			if code := doWith(t, http.MethodGet, srv.URL+"/api/health", "", ck, ""); code != http.StatusUnauthorized {
				t.Errorf("API with cookie %s=%s… = %d", name, val[:3], code)
			}
			if code := doWith(t, http.MethodPut, srv.URL+"/api/settings/agent-send", `{"enabled":true}`, ck, ""); code != http.StatusUnauthorized {
				t.Errorf("agent-send with cookie %s = %d", name, code)
			}
		}
	}
}

// Jede bisher „nur UI“-Route: mit Bearer allein 403, auch wenn der Bearer
// zusätzlich als Cookie mitkommt; mit Sitzung erreichbar.
func TestUIOnlyRoutesNeedSession(t *testing.T) {
	_, srv := newTestAPI(t)
	routes := []struct{ method, path, body string }{
		{http.MethodPut, "/api/settings/agent-send", `{"enabled":false}`},
		{http.MethodPut, "/api/settings/llm-key", `{"api_key":"k"}`},
		{http.MethodPost, "/api/settings/token/rotate", ``},
		{http.MethodPost, "/api/accounts", `{}`},
		{http.MethodPut, "/api/accounts/1", `{}`},
		{http.MethodDelete, "/api/accounts/1", ``},
		{http.MethodPut, "/api/accounts/1/secret", `{"password":"x"}`},
		{http.MethodPut, "/api/proxies/1/secret", `{"password":"x"}`},
		{http.MethodPost, "/api/browser/reset", `{"profile_id":1,"confirm":"PROFIL LOESCHEN"}`},
		{http.MethodPost, "/api/applications/1/resend", ``},
	}
	bearerCookie := &http.Cookie{Name: uiCookie, Value: "t0ken"}
	for _, rt := range routes {
		if code := doWith(t, rt.method, srv.URL+rt.path, rt.body, bearerCookie, "t0ken"); code != http.StatusForbidden {
			t.Errorf("bearer %s %s = %d", rt.method, rt.path, code)
		}
	}
	_, session := loginStatus(t, srv.URL, testUIToken)
	for _, rt := range routes {
		if rt.path == "/api/settings/token/rotate" {
			continue // dreht wirklich; eigener Test
		}
		if code := doWith(t, rt.method, srv.URL+rt.path, rt.body, session, ""); code == http.StatusForbidden || code == http.StatusUnauthorized {
			t.Errorf("session %s %s = %d", rt.method, rt.path, code)
		}
		// Sitzung plus Bearer-Header zählt als Agent.
		if code := doWith(t, rt.method, srv.URL+rt.path, rt.body, session, "t0ken"); code != http.StatusForbidden {
			t.Errorf("session+bearer %s %s = %d", rt.method, rt.path, code)
		}
	}
}

func TestLogoutEndsSessionServerSide(t *testing.T) {
	_, srv := newTestAPI(t)
	_, session := loginStatus(t, srv.URL, testUIToken)
	if code := doWith(t, http.MethodGet, srv.URL+"/", "", session, ""); code != http.StatusOK {
		t.Fatalf("before logout = %d", code)
	}
	if code := doWith(t, http.MethodPost, srv.URL+"/logout", "", session, ""); code != http.StatusSeeOther {
		t.Fatalf("logout = %d", code)
	}
	if code := doWith(t, http.MethodGet, srv.URL+"/", "", session, ""); code != http.StatusSeeOther {
		t.Fatalf("replayed cookie = %d", code)
	}
}

func TestRotateTokensWithConfirmation(t *testing.T) {
	api, srv := newTestAPI(t)
	_, session := loginStatus(t, srv.URL, testUIToken)
	post := func(path string, form url.Values) *http.Response {
		req, _ := http.NewRequest(http.MethodPost, srv.URL+path, strings.NewReader(form.Encode()))
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		req.AddCookie(session)
		resp, err := noRedirect().Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		return resp
	}
	// Ohne Bestätigung passiert nichts.
	if resp := post("/settings/token/rotate", nil); !strings.Contains(resp.Header.Get("Location"), "kind=error") || api.token() != "t0ken" {
		t.Fatal("rotated without confirmation")
	}
	post("/settings/token/rotate", url.Values{"confirm": {rotateConfirm}})
	if api.token() == "t0ken" {
		t.Fatal("MCP token not rotated")
	}
	if code := doWith(t, http.MethodGet, srv.URL+"/api/health", "", nil, "t0ken"); code != http.StatusUnauthorized {
		t.Fatalf("old bearer = %d", code)
	}
	if code := doWith(t, http.MethodGet, srv.URL+"/", "", session, ""); code != http.StatusOK {
		t.Fatalf("UI session after MCP rotate = %d", code)
	}

	if resp := post("/settings/ui-token/rotate", url.Values{"confirm": {"falsch"}}); api.uiToken() != testUIToken || !strings.Contains(resp.Header.Get("Location"), "kind=error") {
		t.Fatal("UI token rotated without confirmation")
	}
	post("/settings/ui-token/rotate", url.Values{"confirm": {uiRotateConfirm}})
	if api.uiToken() == testUIToken || api.uiToken() == api.token() {
		t.Fatal("UI token not rotated or equals bearer")
	}
	if code := doWith(t, http.MethodGet, srv.URL+"/", "", session, ""); code != http.StatusSeeOther {
		t.Fatalf("session after UI rotate = %d", code)
	}
	if resp, _ := loginStatus(t, srv.URL, testUIToken); resp.StatusCode != http.StatusUnauthorized {
		t.Fatal("old UI token still logs in")
	}
}

func TestSessionStoreExpiryAndCap(t *testing.T) {
	s := newSessionStore()
	now := time.Date(2026, 11, 29, 12, 0, 0, 0, time.UTC)
	s.now = func() time.Time { return now }
	id, _ := s.create()
	if !s.valid(id) || s.valid("t0ken") || s.valid(strings.Repeat("a", 64)) {
		t.Fatal("validity wrong")
	}
	now = now.Add(sessionTTL + time.Second)
	if s.valid(id) {
		t.Fatal("expired session still valid")
	}
	for i := 0; i < maxSessions+10; i++ {
		_, _ = s.create()
	}
	if n := len(s.sessions); n > maxSessions {
		t.Fatalf("sessions = %d", n)
	}
}

func TestHandoverWebsocketWithBearerIs401(t *testing.T) {
	_, srv := newTestAPI(t)
	req, _ := http.NewRequest(http.MethodGet, srv.URL+"/handover/1/ws", nil)
	req.Header.Set("Authorization", "Bearer t0ken")
	req.Header.Set("Connection", "Upgrade")
	req.Header.Set("Upgrade", "websocket")
	resp, err := noRedirect().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("ws with bearer = %d", resp.StatusCode)
	}
}
