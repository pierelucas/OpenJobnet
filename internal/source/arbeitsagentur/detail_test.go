package arbeitsagentur

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func fixture(t *testing.T, name string) []byte {
	t.Helper()
	b, err := os.ReadFile("testdata/" + name)
	if err != nil {
		t.Fatal(err)
	}
	return b
}

func TestSearchParsesV6Fixture(t *testing.T) {
	body := fixture(t, "search_v6.json")
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-API-Key") != "jobboerse-jobsuche" {
			t.Errorf("api key = %q", r.Header.Get("X-API-Key"))
		}
		if r.Header.Get("Cookie") != "" {
			t.Error("cookie sent")
		}
		if got := r.URL.Query().Get("angebotsart"); got != "1" {
			t.Errorf("angebotsart = %q", got)
		}
		_, _ = w.Write(body)
	}))
	defer srv.Close()
	a := New()
	a.BaseURL, a.MinInterval = srv.URL, 0
	list, done, err := a.Search(context.Background(), source.Query{Was: "it", Wo: "minden", UmkreisKM: 25, Size: 25}, 1)
	if err != nil {
		t.Fatal(err)
	}
	if done {
		t.Fatal("page 1 of 133 must not be done")
	}
	if len(list) != 3 {
		t.Fatalf("len = %d", len(list))
	}
	first := list[0]
	if first.ExternalID != "10000-1208317116-S" || first.Title != "IT Systems Engineer (m/w/d)" || first.Company != "Midland IT GmbH" {
		t.Fatalf("first = %+v", first)
	}
	if first.Location != "32425 Minden, Westfalen" {
		t.Fatalf("location = %q", first.Location)
	}
	if first.URL != DetailPageBaseURL+"10000-1208317116-S" {
		t.Fatalf("url = %q", first.URL)
	}
	if list[2].ExternalURL == "" {
		t.Fatal("externeURL not mapped")
	}
}

func TestSearchHTTPErrorIsReported(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.Error(w, "No match found for request", http.StatusForbidden)
	}))
	defer srv.Close()
	a := New()
	a.BaseURL, a.MinInterval = srv.URL, 0
	_, _, err := a.Search(context.Background(), source.Query{}, 1)
	var he *HTTPError
	if !errors.As(err, &he) || he.Status != 403 {
		t.Fatalf("err = %v", err)
	}
}

func TestEnrichUsesBase64DetailPath(t *testing.T) {
	var path string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path = r.URL.EscapedPath()
		_, _ = w.Write(fixture(t, "detail_application_email.json"))
	}))
	defer srv.Close()
	a := New()
	a.DetailURL, a.MinInterval = srv.URL, 0
	d, err := a.Enrich(context.Background(), store.Job{ExternalID: "10000-1208317116-S"})
	if err != nil {
		t.Fatal(err)
	}
	if path != "/MTAwMDAtMTIwODMxNzExNi1T" {
		t.Fatalf("path = %q", path)
	}
	// BA-Referenz für den EURES-Kontaktweg (§6.4).
	if d.BARefnr == "" {
		t.Fatal("BARefnr fehlt")
	}
	if got := d.ApplicationEmail(); got != "karriere@firma.example" {
		t.Fatalf("application email = %q, contacts %+v", got, d.Contacts)
	}
	for _, c := range d.Contacts {
		if strings.HasPrefix(c.Value, "datenschutz@") {
			t.Fatal("privacy mailbox kept")
		}
		if c.Source != "api" {
			t.Fatalf("source = %q", c.Source)
		}
	}
}

func TestEnrichFixtures(t *testing.T) {
	cases := []struct {
		file    string
		app     string
		minKeep int
		extURL  bool
	}{
		// "Bewirb Dich über unser Bewerbungsformular … Fragen … Ansprechperson": keine Bewerbungsadresse.
		{"detail_question_contact.json", "", 1, false},
		// "Ihr Kontakt / Name / Personalreferentin / Adresse": Kontakt, keine Bewerbungsadresse.
		{"detail_named_contact.json", "", 1, false},
		{"detail_external.json", "", 0, true},
		{"detail_application_email.json", "karriere@firma.example", 2, false},
	}
	for _, c := range cases {
		t.Run(c.file, func(t *testing.T) {
			d, err := parseDetail(fixture(t, c.file))
			if err != nil {
				t.Fatal(err)
			}
			if got := d.ApplicationEmail(); got != c.app {
				t.Fatalf("application = %q, contacts %+v", got, d.Contacts)
			}
			if len(d.Contacts) < c.minKeep {
				t.Fatalf("contacts = %+v", d.Contacts)
			}
			if (d.ExternalURL != "") != c.extURL {
				t.Fatalf("external url = %q", d.ExternalURL)
			}
		})
	}
}

func TestRequestsKeepMinimumInterval(t *testing.T) {
	var n atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n.Add(1)
		_, _ = w.Write([]byte(`{"ergebnisliste":[],"maxErgebnisse":0}`))
	}))
	defer srv.Close()
	a := New()
	a.BaseURL, a.MinInterval = srv.URL, 80*time.Millisecond
	start := time.Now()
	for i := 0; i < 3; i++ {
		if _, _, err := a.Search(context.Background(), source.Query{}, 1); err != nil {
			t.Fatal(err)
		}
	}
	if el := time.Since(start); el < 160*time.Millisecond {
		t.Fatalf("3 requests in %v, want >= 160ms", el)
	}
	if n.Load() != 3 {
		t.Fatalf("requests = %d", n.Load())
	}
}

func TestParseQueryDefaults(t *testing.T) {
	q, err := New().ParseQuery(`{"was":"it","wo":"minden","umkreis_km":25}`)
	if err != nil {
		t.Fatal(err)
	}
	if q.MaxPages != 3 || q.Size != 25 || q.UmkreisKM != 25 {
		t.Fatalf("q = %+v", q)
	}
	if _, err := New().ParseQuery(`nope`); err == nil {
		t.Fatal("bad json accepted")
	}
}

// Verneinung in der Stellenbeschreibung: keine Bewerbungsadresse, und der
// Hinweis steht der App für Seite und EURES zur Verfügung.
func TestDetailNegatedMail(t *testing.T) {
	body := []byte(`{"refnr":"10000-0000000001-S","stellenangebotsBeschreibung":"Bewerbungen bitte ausschließlich über unser Online-Portal, nicht per E-Mail.\n\nKontakt: bewerbung@firma.example"}`)
	d, err := parseDetail(body)
	if err != nil {
		t.Fatal(err)
	}
	if len(d.Contacts) != 1 || d.Contacts[0].IsApplication {
		t.Fatalf("contacts = %+v", d.Contacts)
	}
	if got := source.HintIntent(&Adapter{}, string(body)); got != source.MailNo {
		t.Fatalf("HintIntent = %v", got)
	}
	if got := source.HintIntent(&Adapter{}, "kein json"); got != source.MailNone {
		t.Fatalf("HintIntent(bad) = %v", got)
	}
}
