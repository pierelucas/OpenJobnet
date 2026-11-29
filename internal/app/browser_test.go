package app

import (
	"errors"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

func TestCheckProxyServer(t *testing.T) {
	ok := []string{"http://proxy:8080", "https://10.0.0.1:443", "socks5://[::1]:1080", "socks5://p.example:1080/"}
	bad := []string{"", "proxy:8080", "ftp://p:21", "http://p", "http://p:0", "http://p:70000",
		"http://u:pw@p:80", "http://p:80/path", "http://p:80?x=1", "javascript:alert(1)"}
	for _, s := range ok {
		if msg := checkProxyServer(s); msg != "" {
			t.Errorf("%q rejected: %s", s, msg)
		}
	}
	for _, s := range bad {
		if checkProxyServer(s) == "" {
			t.Errorf("%q accepted", s)
		}
	}
}

func TestProfileValidationAndProxyPasswordOnlyToWorker(t *testing.T) {
	e := newEnrichEnv(t)
	_, err := e.app.CreateBrowserProfile(e.ctx, store.BrowserProfile{Name: " ", Locale: "deutsch", Timezone: "Mars/Olympus", ProxyID: 9})
	var v *ValidationError
	if !errors.As(err, &v) {
		t.Fatalf("err = %v", err)
	}
	for _, f := range []string{"name", "locale", "timezone", "proxy_id"} {
		if v.Fields[f] == "" {
			t.Errorf("no error for %s", f)
		}
	}
	if _, err := e.app.CreateBrowserProfile(e.ctx, store.BrowserProfile{Name: "x", Timezone: "Local"}); !errors.As(err, &v) {
		t.Fatal("Local accepted")
	}

	pid, err := e.app.CreateProxy(e.ctx, store.Proxy{Name: "P", Server: "socks5://p.example:1080", Username: "u"}, "s3cret-pw")
	if err != nil {
		t.Fatal(err)
	}
	views, _ := e.app.Proxies(e.ctx)
	if len(views) != 1 || !views[0].HasPassword {
		t.Fatalf("views = %+v", views)
	}
	bp, err := e.app.CreateBrowserProfile(e.ctx, store.BrowserProfile{Name: "BA", ProxyID: pid})
	if err != nil {
		t.Fatal(err)
	}
	req, err := e.app.portalOpenRequest(e.ctx, bp, "https://x.example/", "")
	if err != nil {
		t.Fatal(err)
	}
	if req.Proxy == nil || req.Proxy.Password != "s3cret-pw" || req.Locale != "de-DE" {
		t.Fatalf("req = %+v", req)
	}
	// %v / %+v / %#v des Proxys verrät das Passwort nicht.
	for _, s := range []string{req.Proxy.String(), req.Proxy.GoString()} {
		if strings.Contains(s, "s3cret-pw") {
			t.Fatalf("password printed: %s", s)
		}
	}
	// Leeres Passwort beim Update behält es, clear entfernt es.
	if err := e.app.UpdateProxy(e.ctx, store.Proxy{ID: pid, Name: "P2", Server: "http://p.example:3128"}, "", false); err != nil {
		t.Fatal(err)
	}
	if v, _ := e.app.ProxyView(e.ctx, pid); !v.HasPassword || v.Name != "P2" {
		t.Fatalf("after update = %+v", v)
	}
	if err := e.app.UpdateProxy(e.ctx, store.Proxy{ID: pid, Name: "P2", Server: "http://p.example:3128"}, "", true); err != nil {
		t.Fatal(err)
	}
	if v, _ := e.app.ProxyView(e.ctx, pid); v.HasPassword {
		t.Fatal("password not cleared")
	}
}

func TestRemoveProfileDirStaysInsideProfiles(t *testing.T) {
	e := newEnrichEnv(t)
	for _, d := range []string{"", e.app.DataDir, e.app.DataDir + "/profiles", e.app.DataDir + "/profiles/../secrets.json", "/etc"} {
		if err := e.app.removeProfileDir(d, false); err == nil {
			t.Errorf("%q removed", d)
		}
	}
}
