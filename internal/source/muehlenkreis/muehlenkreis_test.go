package muehlenkreis

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func fixture(t *testing.T, name string) string {
	t.Helper()
	b, err := os.ReadFile(filepath.Join("testdata", name))
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

// fakePortal antwortet aus den Fixtures und zeichnet die Requests auf.
type fakePortal struct {
	t    *testing.T
	mu   sync.Mutex
	reqs []*http.Request
	at   []time.Time
	own  string // HTML des eigenen Inserats
}

func (f *fakePortal) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	f.reqs = append(f.reqs, r)
	f.at = append(f.at, time.Now())
	f.mu.Unlock()
	q := r.URL.Query()
	switch {
	case r.URL.Path == "/api/v1/jobnews/location_query":
		_, _ = w.Write([]byte(fixture(f.t, "location_query.json")))
	case r.URL.Path == "/api/v1/jobnews/form_job_list":
		if q.Get("page") == "2" {
			_, _ = w.Write([]byte(fixture(f.t, "search_page2.json")))
			return
		}
		_, _ = w.Write([]byte(fixture(f.t, "search_page1.json")))
	case r.URL.Path == "/jobnet/ang/showangex.php" && q.Get("page") == "top":
		_, _ = w.Write([]byte(f.own))
	case r.URL.Path == "/jobnet/ang/showangex.php":
		switch q.Get("idang") {
		case "1055806960":
			_, _ = w.Write([]byte(fixture(f.t, "frame_eures.html")))
		case "1055978988":
			_, _ = w.Write([]byte(fixture(f.t, "frame_shortview.html")))
		case "1053002111":
			_, _ = w.Write([]byte(fixture(f.t, "frame_own.html")))
		default:
			http.NotFound(w, r)
		}
	case strings.HasPrefix(r.URL.Path, "/jobnet/jobshortview/"):
		_, _ = w.Write([]byte(fixture(f.t, "shortview.html")))
	default:
		http.NotFound(w, r)
	}
}

func newFake(t *testing.T) (*Adapter, *fakePortal) {
	f := &fakePortal{t: t, own: fixture(t, "own_top.html")}
	srv := httptest.NewServer(f)
	t.Cleanup(srv.Close)
	a := New()
	a.BaseURL = srv.URL
	a.Client = srv.Client()
	a.MinInterval = 0
	return a, f
}

func TestInfoAndRegistry(t *testing.T) {
	a := New()
	if a.Info().NeedsLogin || source.RequiresLogin(a) {
		t.Fatal("portal needs no login")
	}
	if err := source.NewRegistry().Register(a); err != nil {
		t.Fatal(err)
	}
	if a.DetailPage(store.Job{}).URL != "" {
		t.Fatal("no browser path expected")
	}
}

func TestParseQuery(t *testing.T) {
	a := New()
	q, err := a.ParseQuery(`{"was":" Erzieher ","wo":"Minden","size":500,"max_pages":9,"umkreis_km":-3}`)
	if err != nil || q.Was != "Erzieher" || q.Wo != "Minden" || q.Size != 25 || q.MaxPages != 5 || q.UmkreisKM != 0 {
		t.Fatalf("q = %+v %v", q, err)
	}
	q, _ = a.ParseQuery(`{"location_id":"1206NW31006"}`)
	if q.Wo != "id:1206NW31006" || q.MaxPages != 3 {
		t.Fatalf("q = %+v", q)
	}
	if _, err := a.ParseQuery(`nope`); err == nil {
		t.Fatal("bad json accepted")
	}
}

func TestSearchPagesAndParams(t *testing.T) {
	a, f := newFake(t)
	ctx := context.Background()
	q, _ := a.ParseQuery(`{"was":"Erzieher","wo":"Minden-Lübbecke","umkreis_km":10,"size":10}`)
	list, done, err := a.Search(ctx, q, 1)
	if err != nil || done || len(list) != 10 {
		t.Fatalf("page 1: %d done=%t %v", len(list), done, err)
	}
	first := list[0]
	if first.ExternalID != "1055978988" || first.Title != "pädagogische Fachkraft für die Schulbegleitung" ||
		first.Company != "Arbeitgeber 1" || !strings.HasSuffix(first.URL, "/1055978988") || first.RawJSON == "" {
		t.Fatalf("first = %+v", first)
	}
	list, done, err = a.Search(ctx, q, 2)
	if err != nil || len(list) != 10 || done {
		t.Fatalf("page 2: %d done=%t %v", len(list), done, err)
	}
	// Ort einmal aufgelöst und gemerkt; Parameter wie die Web-App.
	var locCalls int
	var search *http.Request
	for _, r := range f.reqs {
		if r.URL.Path == "/api/v1/jobnews/location_query" {
			locCalls++
		}
		if r.URL.Path == "/api/v1/jobnews/form_job_list" {
			search = r
		}
	}
	if locCalls != 1 {
		t.Fatalf("location_query calls = %d", locCalls)
	}
	sq := search.URL.Query()
	if sq.Get("sid") != "mi" || sq.Get("location_id") != "1206NW31" || sq.Get("fulltext") != "1" || sq.Get("q") != "Erzieher" ||
		sq.Get("page") != "2" || sq.Get("per_page") != "10" || sq.Get("radius") != "10" {
		t.Fatalf("params = %v", sq)
	}
	// amt=25, Seite 3 mit 10 je Seite wäre die letzte.
	if _, done, _ := parseSearch([]byte(fixture(t, "search_page2.json")), "x", 3, 10); !done {
		t.Fatal("page 3 of 25 should be done")
	}
}

func TestEnrichOwnAdStrictContacts(t *testing.T) {
	a, _ := newFake(t)
	d, err := a.Enrich(context.Background(), store.Job{ExternalID: "1053002111"})
	if err != nil {
		t.Fatal(err)
	}
	if d.ApplicationEmail() != "e.musterfrau@traeger.example" {
		t.Fatalf("application email = %q, contacts %+v", d.ApplicationEmail(), d.Contacts)
	}
	for _, c := range d.Contacts {
		if strings.Contains(c.Value, "jobcenter.example") {
			t.Fatalf("jobcenter address kept: %+v", c)
		}
	}
	if !strings.Contains(d.RawJSON, `"kind":"own"`) || d.ExternalURL != "" {
		t.Fatalf("detail = %+v", d)
	}
}

func TestOwnAdWithoutMailApplicationIsNotApplication(t *testing.T) {
	base := fixture(t, "own_top.html")
	cases := map[string]string{
		"portal":   "Bitte bewerben Sie sich ausschließlich über unser Online-Bewerbungsportal.",
		"no_mail":  "Wir freuen uns auf Ihre Bewerbung!",
		"postal":   "Bewerbungen bitte schriftlich an die unten genannte Anschrift.",
		"no_words": "",
	}
	for name, text := range cases {
		page := strings.Replace(base, "Wir freuen wir uns auf Ihre Bewerbung per Mail! (Anlagen bitte als PDF)", text, 1)
		cs := ContactsFromAd(page)
		var app string
		for _, c := range cs {
			if c.IsApplication {
				app = c.Value
			}
		}
		if app != "" {
			t.Errorf("%s: application address %q", name, app)
		}
		if len(cs) != 1 || cs[0].Value != "e.musterfrau@traeger.example" {
			t.Errorf("%s: contacts = %+v", name, cs)
		}
	}
	// Bewerbungspostfach im Anzeigentext zählt nach der gemeinsamen Regel.
	page := strings.Replace(base, "Betreuung von Kindern", "Unterlagen bitte an bewerbung@traeger.example. Betreuung von Kindern", 1)
	page = strings.Replace(page, "Wir freuen wir uns auf Ihre Bewerbung per Mail! (Anlagen bitte als PDF)", "Online-Bewerbungsportal", 1)
	cs := ContactsFromAd(page)
	var apps []string
	for _, c := range cs {
		if c.IsApplication {
			apps = append(apps, c.Value)
		}
	}
	if len(apps) != 1 || apps[0] != "bewerbung@traeger.example" {
		t.Fatalf("apps = %v (%+v)", apps, cs)
	}
}

func TestEnrichShortviewAndEURES(t *testing.T) {
	a, f := newFake(t)
	ctx := context.Background()
	d, err := a.Enrich(ctx, store.Job{ExternalID: "1055978988"})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(d.ExternalURL, "http://de.indeed.com/job/") || len(d.Contacts) != 0 || !strings.Contains(d.RawJSON, `"kind":"shortview"`) {
		t.Fatalf("shortview = %+v", d)
	}
	n := len(f.reqs)
	d, err = a.Enrich(ctx, store.Job{ExternalID: "1055806960"})
	if err != nil {
		t.Fatal(err)
	}
	if d.ExternalURL != "" || len(d.Contacts) != 0 || !strings.Contains(d.RawJSON, `"ba_refnr":"10001-1004075944-S"`) {
		t.Fatalf("eures = %+v", d)
	}
	if d.BARefnr != "10001-1004075944-S" || d.EURESID != "MTAwMDEtMTAwNDA3NTk0NC1TIDE" {
		t.Fatalf("eures ids = %q %q", d.BARefnr, d.EURESID)
	}
	// Nur der Rahmen, kein Abruf über den EURES-Proxy.
	if len(f.reqs)-n != 1 {
		t.Fatalf("eures requests = %d", len(f.reqs)-n)
	}
	if _, err := a.Enrich(ctx, store.Job{ExternalID: "../etc"}); err == nil {
		t.Fatal("invalid id accepted")
	}
	if _, err := a.Enrich(ctx, store.Job{ExternalID: "42"}); err == nil {
		t.Fatal("404 frame accepted")
	}
}

func TestMinIntervalBetweenRequests(t *testing.T) {
	a, f := newFake(t)
	a.MinInterval = 60 * time.Millisecond
	ctx := context.Background()
	_, _ = a.Enrich(ctx, store.Job{ExternalID: "1053002111"})
	if len(f.at) != 2 {
		t.Fatalf("requests = %d", len(f.at))
	}
	if gap := f.at[1].Sub(f.at[0]); gap < 55*time.Millisecond {
		t.Fatalf("gap = %v", gap)
	}
}

func TestFixturesHaveNoRealPeople(t *testing.T) {
	entries, _ := os.ReadDir("testdata")
	for _, e := range entries {
		b, _ := os.ReadFile(filepath.Join("testdata", e.Name()))
		for _, m := range emailRe.FindAllString(string(b), -1) {
			if !strings.HasSuffix(m, ".example") {
				t.Errorf("%s: real-looking address %s", e.Name(), m)
			}
		}
	}
}

// Verneint „Bewerbungsverfahren“ den Mailweg, ist die Arbeitgeber-Adresse
// keine Bewerbungsadresse; widersprüchlich: kein Kontakt.
func TestOwnAdNegatedMailIsNotApplication(t *testing.T) {
	base := fixture(t, "own_top.html")
	orig := "Wir freuen wir uns auf Ihre Bewerbung per Mail! (Anlagen bitte als PDF)"
	cases := []struct {
		name, text string
		contacts   int
	}{
		{"keine Mail", "Bitte keine Bewerbung per E-Mail, nur über unser Portal.", 1},
		{"nicht berücksichtigt", "Bewerbungen per E-Mail werden nicht berücksichtigt.", 1},
		{"en", "Please do not email your application.", 1},
		{"widersprüchlich", "Bewerbung per Mail. Keine Bewerbungen per E-Mail.", 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			cs := ContactsFromAd(strings.Replace(base, orig, c.text, 1))
			if len(cs) != c.contacts {
				t.Fatalf("contacts = %+v", cs)
			}
			for _, x := range cs {
				if x.IsApplication {
					t.Fatalf("application address %q", x.Value)
				}
			}
		})
	}
}
