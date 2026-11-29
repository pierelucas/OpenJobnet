package httpapi

import (
	"net/http"
	"net/url"
	"os"
	"strings"
	"testing"
)

func TestAccountEditInUI(t *testing.T) {
	api, srv := newTestAPI(t)
	c := cookieClient(t, srv.URL)
	form := url.Values{
		"label": {"Privat"}, "host": {"smtp.example.com"}, "port": {"587"}, "username": {"ich"},
		"password": {"smtp-geheim-1"}, "from_address": {"ich@example.com"}, "mailbox_type": {"own_domain"},
		"daily_cap": {"30"}, "min_interval_seconds": {"45"}, "imap_port": {"993"},
	}
	r, err := c.PostForm(srv.URL+"/accounts", form)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if r.StatusCode != http.StatusSeeOther || strings.Contains(r.Header.Get("Location"), "kind=error") {
		t.Fatalf("create = %d %s", r.StatusCode, r.Header.Get("Location"))
	}

	page, err := c.Get(srv.URL + "/accounts?edit=1")
	if err != nil {
		t.Fatal(err)
	}
	b := readBody(t, page)
	page.Body.Close()
	if !strings.Contains(b, `action="/accounts/1"`) || !strings.Contains(b, `value="smtp.example.com"`) || strings.Contains(b, "smtp-geheim-1") {
		t.Fatal("edit form not prefilled or password shown")
	}

	// Ändern ohne Passwort behält das gespeicherte.
	form.Set("password", "")
	form.Set("daily_cap", "20")
	form.Set("label", "Privat 2")
	r, err = c.PostForm(srv.URL+"/accounts/1", form)
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if strings.Contains(r.Header.Get("Location"), "kind=error") {
		t.Fatalf("update = %s", r.Header.Get("Location"))
	}
	acc, err := api.App.Account(t.Context(), 1)
	if err != nil || acc.DailyCap != 20 || acc.Label != "Privat 2" {
		t.Fatalf("acc = %+v %v", acc, err)
	}
	sec, _ := os.ReadFile(api.App.SecretsPath)
	if !strings.Contains(string(sec), "smtp-geheim-1") {
		t.Fatal("password lost on update")
	}

	// Ungültige Werte werden abgelehnt, nichts ändert sich.
	form.Set("min_interval_seconds", "5")
	r, _ = c.PostForm(srv.URL+"/accounts/1", form)
	r.Body.Close()
	if !strings.Contains(r.Header.Get("Location"), "kind=error") {
		t.Fatal("invalid interval accepted")
	}
	// Der Bearer kommt an diese Formularroute nicht heran (keine Sitzung).
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/accounts/1", strings.NewReader(form.Encode()))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Authorization", "Bearer t0ken")
	resp, err := noRedirect().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("bearer on UI form = %d", resp.StatusCode)
	}
}
