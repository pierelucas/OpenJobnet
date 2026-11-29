package httpapi

import (
	"net/http"
	"net/url"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/queue"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func TestLocalTarget(t *testing.T) {
	cases := map[string]string{
		"":                  "/",
		"/jobs?status=x":    "/jobs?status=x",
		"//evil.example/":   "/",
		"/\\evil.example":   "/",
		"https://evil.test": "/",
		"jobs":              "/",
		"/a\r\nSet-Cookie:": "/",
	}
	for in, want := range cases {
		if got := localTarget(in); got != want {
			t.Errorf("localTarget(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestLoginRejectsOpenRedirect(t *testing.T) {
	_, srv := newTestAPI(t)
	resp, err := noRedirect().PostForm(srv.URL+"/login", url.Values{"token": {testUIToken}, "next": {"//evil.example/x"}})
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if loc := resp.Header.Get("Location"); loc != "/" {
		t.Fatalf("Location = %q", loc)
	}
}

func TestBearerCannotChangeHumanDecisions(t *testing.T) {
	_, srv := newTestAPI(t)
	cases := []struct{ method, path, body string }{
		{http.MethodPut, "/api/settings/agent-send", `{"enabled":true}`},
		{http.MethodPut, "/api/settings/llm-key", `{"key":"x"}`},
		{http.MethodPost, "/api/settings/token/rotate", ``},
		{http.MethodPost, "/api/accounts", `{}`},
		{http.MethodPut, "/api/accounts/1", `{"daily_cap":9999}`},
		{http.MethodDelete, "/api/accounts/1", ``},
		{http.MethodPut, "/api/accounts/1/secret", `{"password":"x"}`},
		{http.MethodPut, "/api/proxies/1/secret", `{"password":"x"}`},
	}
	for _, c := range cases {
		if resp := bearerJSON(t, c.method, srv.URL+c.path, c.body); resp.StatusCode != http.StatusForbidden {
			t.Errorf("%s %s = %d", c.method, c.path, resp.StatusCode)
		}
	}
}

func TestBearerQueueSendNeedsAgentPermission(t *testing.T) {
	api, srv := newTestAPI(t)
	api.Queue = queue.New(api.App.Store, api.App.SecretsPath, func(store.Account, string) mail.Sender {
		t.Fatal("SMTP opened without agent permission")
		return nil
	})
	if resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/queue/send", `{"account_id":1}`); resp.StatusCode != http.StatusForbidden {
		t.Fatalf("agent send = %d", resp.StatusCode)
	}
}

func TestCookieWritesNeedSameOrigin(t *testing.T) {
	_, srv := newTestAPI(t)
	c := cookieClient(t, srv.URL)
	post := func(origin, site string) int {
		req, _ := http.NewRequest(http.MethodPost, srv.URL+"/browser/proxies", strings.NewReader("name=P&server=http%3A%2F%2Fp%3A1"))
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		if origin != "" {
			req.Header.Set("Origin", origin)
		}
		if site != "" {
			req.Header.Set("Sec-Fetch-Site", site)
		}
		resp, err := c.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		return resp.StatusCode
	}
	if code := post("http://127.0.0.1:1", ""); code != http.StatusForbidden {
		t.Fatalf("other port = %d", code)
	}
	if code := post("", "same-site"); code != http.StatusForbidden {
		t.Fatalf("same-site = %d", code)
	}
	if code := post(srv.URL, "same-origin"); code != http.StatusSeeOther {
		t.Fatalf("same origin = %d", code)
	}
	if code := post("", ""); code != http.StatusSeeOther {
		t.Fatalf("no headers = %d", code)
	}
}

func TestLoginPageHasForm(t *testing.T) {
	_, srv := newTestAPI(t)
	resp, err := http.Get(srv.URL + "/login")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if b := readBody(t, resp); !strings.Contains(b, `name="token"`) || !strings.Contains(b, "ui.token") {
		t.Fatalf("login page = %q", b)
	}
}

func TestFaviconIsServed(t *testing.T) {
	_, srv := newTestAPI(t)
	resp, err := http.Get(srv.URL + "/favicon.ico")
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusOK || resp.Header.Get("Content-Type") != "image/svg+xml" {
		t.Fatalf("favicon = %d %s", resp.StatusCode, resp.Header.Get("Content-Type"))
	}
}
