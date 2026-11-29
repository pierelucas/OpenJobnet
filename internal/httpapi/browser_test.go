package httpapi

import (
	"encoding/json"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func cookieClient(t *testing.T, srvURL string) *http.Client {
	t.Helper()
	c := noRedirect()
	form := url.Values{"token": {testUIToken}}
	resp, err := c.PostForm(srvURL+"/login", form)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	var cookies []*http.Cookie
	cookies = append(cookies, resp.Cookies()...)
	if len(cookies) == 0 {
		t.Fatal("no session cookie")
	}
	c.Transport = cookieTransport{cookies: cookies}
	return c
}

type cookieTransport struct{ cookies []*http.Cookie }

func (c cookieTransport) RoundTrip(r *http.Request) (*http.Response, error) {
	for _, ck := range c.cookies {
		r.AddCookie(ck)
	}
	return http.DefaultTransport.RoundTrip(r)
}

func readBody(t *testing.T, resp *http.Response) string {
	t.Helper()
	b, _ := io.ReadAll(resp.Body)
	return string(b)
}

func TestProxyAPIValidatesAndHidesPassword(t *testing.T) {
	api, srv := newTestAPI(t)

	resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/proxies", `{"name":"","server":"http://user:pw@proxy:80"}`)
	if resp.StatusCode != http.StatusUnprocessableEntity {
		t.Fatalf("invalid = %d", resp.StatusCode)
	}
	var verr struct {
		Fields map[string]string `json:"fields"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&verr)
	if verr.Fields["name"] == "" || verr.Fields["server"] == "" {
		t.Fatalf("fields = %+v", verr.Fields)
	}

	// Der Agent setzt kein Passwort.
	if resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/proxies", `{"name":"P","server":"socks5://proxy.example:1080","password":"geheim-123"}`); resp.StatusCode != http.StatusForbidden {
		t.Fatalf("agent password = %d", resp.StatusCode)
	}

	c := cookieClient(t, srv.URL)
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/proxies", strings.NewReader(`{"name":"P","server":"socks5://proxy.example:1080","username":"u","password":"geheim-123"}`))
	req.Header.Set("Content-Type", "application/json")
	resp, err := c.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	body := readBody(t, resp)
	resp.Body.Close()
	if resp.StatusCode != http.StatusCreated || strings.Contains(body, "geheim-123") || !strings.Contains(body, `"has_password":true`) {
		t.Fatalf("create = %d %s", resp.StatusCode, body)
	}

	for _, u := range []string{"/api/proxies", "/api/proxies/1"} {
		resp := bearerJSON(t, http.MethodGet, srv.URL+u, "")
		if b := readBody(t, resp); strings.Contains(b, "geheim-123") || resp.StatusCode != http.StatusOK {
			t.Fatalf("GET %s = %d %s", u, resp.StatusCode, b)
		}
	}
	page, err := c.Get(srv.URL + "/browser?edit_proxy=1")
	if err != nil {
		t.Fatal(err)
	}
	if b := readBody(t, page); strings.Contains(b, "geheim-123") || !strings.Contains(b, "gesetzt") {
		t.Fatal("password shown on /browser or missing state")
	}
	page.Body.Close()
	sec, _ := os.ReadFile(api.App.SecretsPath)
	if !strings.Contains(string(sec), "geheim-123") {
		t.Fatal("password not in secrets.json")
	}

	// Profil mit Proxy; Proxy ist dann nicht löschbar.
	resp = bearerJSON(t, http.MethodPost, srv.URL+"/api/profiles", `{"name":"BA","locale":"de-DE","timezone":"Europe/Berlin","proxy_id":1}`)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("profile = %d %s", resp.StatusCode, readBody(t, resp))
	}
	if resp := bearerJSON(t, http.MethodDelete, srv.URL+"/api/proxies/1", ""); resp.StatusCode != http.StatusConflict {
		t.Fatalf("delete used proxy = %d", resp.StatusCode)
	}
	if resp := bearerJSON(t, http.MethodPut, srv.URL+"/api/profiles/1", `{"name":"BA","locale":"deutsch","timezone":"Mars/Olympus"}`); resp.StatusCode != http.StatusUnprocessableEntity {
		t.Fatalf("bad profile = %d", resp.StatusCode)
	}
	if resp := bearerJSON(t, http.MethodPut, srv.URL+"/api/profiles/1", `{"name":"BA2","locale":"en-US","timezone":"UTC","humanize":false}`); resp.StatusCode != http.StatusOK {
		t.Fatalf("update profile = %d", resp.StatusCode)
	}
	if resp := bearerJSON(t, http.MethodDelete, srv.URL+"/api/proxies/1", ""); resp.StatusCode != http.StatusOK {
		t.Fatalf("delete proxy = %d", resp.StatusCode)
	}
	sec, _ = os.ReadFile(api.App.SecretsPath)
	if strings.Contains(string(sec), "geheim-123") {
		t.Fatal("password left in secrets.json after delete")
	}
}

func TestBrowserResetAndProfileDelete(t *testing.T) {
	api, srv := newTestAPI(t)
	resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/profiles", `{"name":"BA"}`)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("profile = %d", resp.StatusCode)
	}
	dir := filepath.Join(api.App.DataDir, "profiles", "1")
	if err := os.WriteFile(filepath.Join(dir, "cookies.sqlite"), []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	if resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/browser/reset", `{"profile_id":1,"confirm":"PROFIL LOESCHEN"}`); resp.StatusCode != http.StatusForbidden {
		t.Fatalf("agent reset = %d", resp.StatusCode)
	}
	c := cookieClient(t, srv.URL)
	r, err := c.PostForm(srv.URL+"/browser/reset", url.Values{"profile_id": {"1"}, "confirm": {"profil loeschen"}})
	if err != nil {
		t.Fatal(err)
	}
	if b := readBody(t, r); r.StatusCode != http.StatusUnprocessableEntity || !strings.Contains(b, "Bitte exakt") {
		t.Fatalf("wrong confirm = %d", r.StatusCode)
	}
	r.Body.Close()
	r, err = c.PostForm(srv.URL+"/browser/reset", url.Values{"profile_id": {"1"}, "confirm": {"PROFIL LOESCHEN"}})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if r.StatusCode != http.StatusSeeOther {
		t.Fatalf("reset = %d", r.StatusCode)
	}
	if _, err := os.Stat(filepath.Join(dir, "cookies.sqlite")); !os.IsNotExist(err) {
		t.Fatal("profile data not removed")
	}
	if st, err := os.Stat(dir); err != nil || st.Mode().Perm() != 0o700 {
		t.Fatalf("dir = %v %v", st, err)
	}
	r, err = c.PostForm(srv.URL+"/browser/profiles/1/delete", nil)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if _, err := os.Stat(dir); !os.IsNotExist(err) {
		t.Fatal("profile dir left after delete")
	}
}

func TestBrowserFormShowsFieldErrors(t *testing.T) {
	_, srv := newTestAPI(t)
	c := cookieClient(t, srv.URL)
	r, err := c.PostForm(srv.URL+"/browser/proxies", url.Values{"name": {"P"}, "server": {"ftp://x"}, "password": {"pw-nicht-zeigen"}})
	if err != nil {
		t.Fatal(err)
	}
	b := readBody(t, r)
	r.Body.Close()
	if r.StatusCode != http.StatusUnprocessableEntity || !strings.Contains(b, `id="x-server-err"`) || strings.Contains(b, "pw-nicht-zeigen") {
		t.Fatalf("proxy form = %d", r.StatusCode)
	}
	if !strings.Contains(b, `value="ftp://x"`) {
		t.Fatal("entered value lost")
	}
	r, err = c.PostForm(srv.URL+"/browser/profiles", url.Values{"name": {"BA"}, "locale": {"de-DE"}, "timezone": {"Europe/Berlin"}, "humanize": {"1"}})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if r.StatusCode != http.StatusSeeOther {
		t.Fatalf("profile form = %d", r.StatusCode)
	}
	page, _ := c.Get(srv.URL + "/")
	if b := readBody(t, page); !strings.Contains(b, `name="browser_profile_id"`) || !strings.Contains(b, ">BA<") {
		t.Fatal("dashboard has no browser profile select")
	}
	page.Body.Close()
}
