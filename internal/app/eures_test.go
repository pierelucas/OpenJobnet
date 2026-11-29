package app

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/source/eures"
)

type fakeEURESPath struct {
	ids      []string
	contacts []source.Contact
	err      error
}

func (f *fakeEURESPath) Contacts(_ context.Context, id string) ([]source.Contact, error) {
	f.ids = append(f.ids, id)
	return f.contacts, f.err
}
func (f *fakeEURESPath) Snapshot(context.Context) eures.State { return eures.State{DailyLimit: 50} }

// EURES-Weg vor dem Browser: Bewerbungsadresse aus EURES macht die Stelle
// ready, ohne Browser und ohne Sicherheitsabfrage.
func TestEnrichEURESBeforeBrowser(t *testing.T) {
	e := newEnrichEnv(t)
	path := &fakeEURESPath{contacts: []source.Contact{{Kind: "email", Value: "e.musterfrau@arbeitgeber.example", Source: "eures", IsApplication: true}}}
	e.app.EURES = path
	e.prov.details["10001-1000000000-S"] = source.Detail{RawJSON: `{}`, BARefnr: "10001-1000000000-S"}
	id := e.job(t, "10001-1000000000-S", "")
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)})
	if err != nil {
		t.Fatal(err)
	}
	if res.Status != "ready" || res.Channel != "email" || res.Email != "e.musterfrau@arbeitgeber.example" {
		t.Fatalf("res = %+v", res)
	}
	if len(path.ids) != 1 || path.ids[0] != "MTAwMDEtMTAwMDAwMDAwMC1TIDE" {
		t.Fatalf("ids = %v", path.ids)
	}
	if len(e.browser.opened) != 0 {
		t.Fatal("browser opened although EURES had the address")
	}
	cs, _ := e.st.Contacts(e.ctx, id)
	if len(cs) != 1 || cs[0].Source != "eures" {
		t.Fatalf("contacts = %+v", cs)
	}
	// detail_json bleibt das Provider-JSON, kein EURES-JSON.
	if j := e.status(t, id); strings.Contains(j.DetailJSON, "musterfrau") {
		t.Fatal("EURES data in detail_json")
	}
}

// Aus, Fehler oder nur Ansprechperson: kein Abbruch, weiter wie bisher.
func TestEnrichEURESOffOrFailingFallsBack(t *testing.T) {
	cases := []struct {
		name   string
		off    bool
		path   *fakeEURESPath
		calls  int
		status string
	}{
		{"off", true, &fakeEURESPath{}, 0, "needs_contact"},
		{"blocked", false, &fakeEURESPath{err: eures.ErrBlocked}, 1, "needs_contact"},
		{"limit", false, &fakeEURESPath{err: eures.ErrDailyLimit}, 1, "needs_contact"},
		{"contact_only", false, &fakeEURESPath{contacts: []source.Contact{{Kind: "email", Value: "e.musterfrau@arbeitgeber.example", Source: "eures"}}}, 1, "needs_contact"},
	}
	for _, tc := range cases {
		e := newEnrichEnv(t)
		e.app.EURES = tc.path
		if tc.off {
			if err := e.app.SetEURESEnabled(e.ctx, false); err != nil {
				t.Fatal(err)
			}
		}
		e.prov.details["10001-1000000000-S"] = source.Detail{RawJSON: `{}`, BARefnr: "10001-1000000000-S"}
		id := e.job(t, "10001-1000000000-S", "")
		res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{})
		if err != nil {
			t.Fatalf("%s: %v", tc.name, err)
		}
		if res.Status != tc.status || len(tc.path.ids) != tc.calls {
			t.Fatalf("%s: res=%+v calls=%d", tc.name, res, len(tc.path.ids))
		}
	}
	// Ohne BA-Referenz kein EURES.
	e := newEnrichEnv(t)
	path := &fakeEURESPath{}
	e.app.EURES = path
	e.prov.details["x"] = source.Detail{RawJSON: `{}`}
	if _, err := e.app.EnrichJob(e.ctx, e.job(t, "x", ""), EnrichOptions{}); err != nil || len(path.ids) != 0 {
		t.Fatalf("non-BA: %v calls=%d", err, len(path.ids))
	}
	if st := e.app.EURESState(e.ctx); !st.Available || !st.Enabled {
		t.Fatalf("state = %+v", st)
	}
}

// Echter Client gegen Fake-Server: Tageszähler im Store, ehrlicher Pfad.
func TestEnrichEURESClientWithStoreCounter(t *testing.T) {
	e := newEnrichEnv(t)
	var got int
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		got++
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"preferredLanguage":"de","jvProfiles":{"de":{"description":"","applicationInstructions":["Bewerbungsart: Per E-Mail"],"personContacts":[{"givenName":"Erika","familyName":"Musterfrau","communications":{"emails":[{"uri":"e.musterfrau@arbeitgeber.example"}]}}]}}}`))
	}))
	defer srv.Close()
	c := eures.New(e.st)
	c.BaseURL, c.HTTP = srv.URL+"/", srv.Client()
	c.Sleep = func(context.Context, time.Duration) error { return nil }
	c.DailyLimit = 1
	e.app.EURES = c
	e.prov.details["10001-1000000000-S"] = source.Detail{RawJSON: `{}`, BARefnr: "10001-1000000000-S"}
	e.prov.details["10001-2000000000-S"] = source.Detail{RawJSON: `{}`, BARefnr: "10001-2000000000-S"}
	res, err := e.app.EnrichJob(e.ctx, e.job(t, "10001-1000000000-S", ""), EnrichOptions{})
	if err != nil || res.Status != "ready" {
		t.Fatalf("first = %+v %v", res, err)
	}
	// Tagesgrenze 1: zweite Stelle ohne Anfrage.
	res, err = e.app.EnrichJob(e.ctx, e.job(t, "10001-2000000000-S", ""), EnrichOptions{})
	if err != nil || res.Status != "needs_contact" || got != 1 {
		t.Fatalf("second = %+v %v requests=%d", res, err, got)
	}
	if st := e.app.EURESState(e.ctx); st.RequestsToday != 1 || st.DailyLimit != 1 {
		t.Fatalf("state = %+v", st)
	}
}
