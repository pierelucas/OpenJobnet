package worker

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestPortalClientRoundTrip(t *testing.T) {
	var opened PortalOpenRequest
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer tok" {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		switch r.URL.Path {
		case "/portal/open":
			_ = json.NewDecoder(r.Body).Decode(&opened)
			_, _ = w.Write([]byte(`{"state":"needs_human","reason":"captcha","display":":42"}`))
		case "/portal/contacts":
			var body map[string]string
			_ = json.NewDecoder(r.Body).Decode(&body)
			if body["selector"] != "#k" || body["heading"] != "H" {
				t.Errorf("body = %v", body)
			}
			_, _ = w.Write([]byte(`{"candidates":[{"email":"jobs@firma.example","context":"H","mailto":true}]}`))
		case "/portal/close":
			_, _ = w.Write([]byte(`{"state":"closed"}`))
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer srv.Close()
	p := &Process{URL: srv.URL, Token: "tok", alive: true, done: make(chan struct{})}
	ctx := context.Background()
	st, err := p.PortalOpen(ctx, PortalOpenRequest{ProfileDir: "/x", URL: "https://example.org", Proxy: &ProxyConfig{Server: "http://p:1", Password: "pw"}, ConsentSelector: "#c"})
	if err != nil || st.State != "needs_human" || st.Display != ":42" {
		t.Fatalf("open = %+v, %v", st, err)
	}
	if opened.Proxy == nil || opened.Proxy.Password != "pw" || opened.ConsentSelector != "#c" {
		t.Fatalf("worker got %+v", opened)
	}
	c, err := p.PortalContacts(ctx, "#k", "H")
	if err != nil || len(c) != 1 || !c[0].Mailto {
		t.Fatalf("contacts = %+v, %v", c, err)
	}
	if st, err := p.PortalClose(ctx); err != nil || st.State != "closed" {
		t.Fatalf("close = %+v, %v", st, err)
	}
}

func TestProxyConfigStringHidesPassword(t *testing.T) {
	c := ProxyConfig{Server: "http://p:1", Username: "u", Password: "geheim"}
	for _, s := range []string{fmt.Sprint(c), fmt.Sprintf("%v", c), fmt.Sprintf("%+v", c), fmt.Sprintf("%#v", c), fmt.Sprint(&c)} {
		if strings.Contains(s, "geheim") {
			t.Fatalf("password leaked: %s", s)
		}
	}
}
