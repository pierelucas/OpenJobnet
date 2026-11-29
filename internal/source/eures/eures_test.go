package eures

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"regexp"
	"strings"
	"sync"
	"testing"
	"time"
)

type memCounter struct {
	mu sync.Mutex
	m  map[string]int
}

func (c *memCounter) DailyCount(_ context.Context, key, day string) (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.m[key+day], nil
}
func (c *memCounter) IncrementDaily(_ context.Context, key, day string) (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.m == nil {
		c.m = map[string]int{}
	}
	c.m[key+day]++
	return c.m[key+day], nil
}

type clock struct {
	t      time.Time
	slept  []time.Duration
	rmutex sync.Mutex
}

func (c *clock) now() time.Time { c.rmutex.Lock(); defer c.rmutex.Unlock(); return c.t }
func (c *clock) sleep(_ context.Context, d time.Duration) error {
	c.rmutex.Lock()
	defer c.rmutex.Unlock()
	c.slept = append(c.slept, d)
	c.t = c.t.Add(d)
	return nil
}
func (c *clock) advance(d time.Duration) { c.rmutex.Lock(); c.t = c.t.Add(d); c.rmutex.Unlock() }

type fakeEURES struct {
	mu       sync.Mutex
	status   int
	ctype    string
	body     string
	retry    string
	requests []*http.Request
}

func (f *fakeEURES) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.requests = append(f.requests, r.Clone(context.Background()))
	if f.retry != "" {
		w.Header().Set("Retry-After", f.retry)
	}
	ct := f.ctype
	if ct == "" {
		ct = "application/json"
	}
	w.Header().Set("Content-Type", ct)
	st := f.status
	if st == 0 {
		st = 200
	}
	w.WriteHeader(st)
	_, _ = w.Write([]byte(f.body))
}

func fixture(t *testing.T, name string) string {
	t.Helper()
	b, err := os.ReadFile("testdata/" + name)
	if err != nil {
		t.Fatal(err)
	}
	return string(b)
}

func newTestClient(t *testing.T, f *fakeEURES) (*Client, *clock, *memCounter) {
	t.Helper()
	srv := httptest.NewServer(f)
	t.Cleanup(srv.Close)
	clk := &clock{t: time.Date(2026, 11, 29, 12, 0, 0, 0, time.Local)}
	cnt := &memCounter{}
	c := New(cnt)
	c.BaseURL = srv.URL + "/eures/api/jv-searchengine/public/jv/id/"
	c.HTTP = srv.Client()
	c.Now, c.Sleep = clk.now, clk.sleep
	return c, clk, cnt
}

const testID = "MTAwMDEtMTAwMDAwMDAwMC1TIDE"

func TestIDFromRefnr(t *testing.T) {
	id, err := IDFromRefnr("10001-1000000000-S")
	if err != nil || id != testID {
		t.Fatalf("id = %q %v", id, err)
	}
	for _, bad := range []string{"", "abc", "10001-1000000000-S 1", "../../x"} {
		if _, err := IDFromRefnr(bad); !errors.Is(err, ErrBadID) {
			t.Errorf("%q: %v", bad, err)
		}
	}
	if ValidID("../x") || ValidID("a b") || !ValidID(testID) {
		t.Fatal("ValidID")
	}
}

// Strenge Kontaktregel: Ansprechperson nur mit „per E-Mail“ als Bewerbungsweg.
func TestContactsStrictRule(t *testing.T) {
	cases := []struct {
		file    string
		want    map[string]bool // Adresse → Bewerbungsflag
		missing []string
	}{
		{"vacancy_mail.json", map[string]bool{"e.musterfrau@arbeitgeber.example": true}, nil},
		{"vacancy_portal.json", map[string]bool{"e.musterfrau@arbeitgeber.example": false}, nil},
		{"vacancy_text.json", map[string]bool{"e.musterfrau@arbeitgeber.example": false, "bewerbung@arbeitgeber.example": true}, []string{"datenschutz@arbeitgeber.example"}},
		{"vacancy_none.json", map[string]bool{}, nil},
	}
	for _, tc := range cases {
		f := &fakeEURES{body: fixture(t, tc.file)}
		c, _, _ := newTestClient(t, f)
		got, err := c.Contacts(context.Background(), testID)
		if err != nil {
			t.Fatalf("%s: %v", tc.file, err)
		}
		if len(got) != len(tc.want) {
			t.Fatalf("%s: got %+v", tc.file, got)
		}
		apps := 0
		for _, g := range got {
			want, ok := tc.want[g.Value]
			if !ok || want != g.IsApplication || g.Source != "eures" || g.Kind != "email" {
				t.Errorf("%s: %+v", tc.file, g)
			}
			if g.IsApplication {
				apps++
			}
			for _, m := range tc.missing {
				if g.Value == m {
					t.Errorf("%s: %s nicht verworfen", tc.file, m)
				}
			}
		}
		if apps > 1 {
			t.Errorf("%s: %d Bewerbungsadressen", tc.file, apps)
		}
	}
}

// Ehrliche Anfrage: Pfad, User-Agent, keine Cookies, keine Auth-Header.
func TestRequestIsHonest(t *testing.T) {
	f := &fakeEURES{body: fixture(t, "vacancy_none.json")}
	c, _, _ := newTestClient(t, f)
	if _, err := c.Contacts(context.Background(), testID); err != nil {
		t.Fatal(err)
	}
	r := f.requests[0]
	if r.URL.Path != "/eures/api/jv-searchengine/public/jv/id/"+testID || r.URL.Query().Get("requestLang") != "de" {
		t.Fatalf("url = %s", r.URL)
	}
	if r.Header.Get("User-Agent") != UserAgent || !strings.HasPrefix(UserAgent, "SpamThatJob/") {
		t.Fatalf("ua = %q", r.Header.Get("User-Agent"))
	}
	for _, h := range []string{"Cookie", "Authorization", "Referer", "Origin", "X-Forwarded-For"} {
		if r.Header.Get(h) != "" {
			t.Errorf("header %s gesetzt", h)
		}
	}
	if BaseURL != "https://europa.eu/eures/api/jv-searchengine/public/jv/id/" {
		t.Fatal("BaseURL geändert")
	}
}

// Mindestabstand ≥ 10 s, auch wenn weniger konfiguriert ist.
func TestMinInterval(t *testing.T) {
	f := &fakeEURES{body: fixture(t, "vacancy_none.json")}
	c, clk, _ := newTestClient(t, f)
	c.MinInterval = time.Second
	for i := 0; i < 3; i++ {
		if _, err := c.Contacts(context.Background(), testID); err != nil {
			t.Fatal(err)
		}
		clk.advance(2 * time.Second)
	}
	if len(clk.slept) != 2 || clk.slept[0] != 8*time.Second || clk.slept[1] != 8*time.Second {
		t.Fatalf("slept = %v", clk.slept)
	}
}

// Tagesgrenze: dauerhaft gezählt, Versuch zählt, nächster Tag frei.
func TestDailyLimit(t *testing.T) {
	f := &fakeEURES{body: fixture(t, "vacancy_none.json")}
	c, clk, cnt := newTestClient(t, f)
	c.DailyLimit = 2
	for i := 0; i < 2; i++ {
		if _, err := c.Contacts(context.Background(), testID); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrDailyLimit) {
		t.Fatalf("third = %v", err)
	}
	if len(f.requests) != 2 {
		t.Fatalf("requests = %d", len(f.requests))
	}
	// Neuer Client (Neustart), gleicher Zähler: weiter gesperrt.
	c2 := New(cnt)
	c2.BaseURL, c2.HTTP, c2.Now, c2.Sleep, c2.DailyLimit = c.BaseURL, c.HTTP, clk.now, clk.sleep, 2
	if _, err := c2.Contacts(context.Background(), testID); !errors.Is(err, ErrDailyLimit) {
		t.Fatalf("after restart = %v", err)
	}
	if st := c2.Snapshot(context.Background()); st.RequestsToday != 2 || st.DailyLimit != 2 {
		t.Fatalf("status = %+v", st)
	}
	clk.advance(24 * time.Hour)
	if _, err := c2.Contacts(context.Background(), testID); err != nil {
		t.Fatalf("next day = %v", err)
	}
}

// Backoff bei 429, 5xx und 401: keine Anfrage bis zum Ablauf, exponentiell.
func TestBackoff(t *testing.T) {
	for _, code := range []int{429, 500, 503, 401} {
		f := &fakeEURES{status: code}
		c, clk, _ := newTestClient(t, f)
		if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrBackoff) {
			t.Fatalf("%d: %v", code, err)
		}
		if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrBackoff) || len(f.requests) != 1 {
			t.Fatalf("%d: during backoff: %v, %d requests", code, err, len(f.requests))
		}
		st := c.Snapshot(context.Background())
		if got := st.BackoffUntil.Sub(clk.now()); got != time.Minute {
			t.Fatalf("%d: first backoff = %v", code, got)
		}
		clk.advance(time.Minute)
		_, _ = c.Contacts(context.Background(), testID)
		if got := c.Snapshot(context.Background()).BackoffUntil.Sub(clk.now()); got != 2*time.Minute {
			t.Fatalf("%d: second backoff = %v", code, got)
		}
		// Erfolg setzt die Stufe zurück.
		f.mu.Lock()
		f.status, f.body = 200, fixture(t, "vacancy_none.json")
		f.mu.Unlock()
		clk.advance(2 * time.Minute)
		if _, err := c.Contacts(context.Background(), testID); err != nil {
			t.Fatalf("%d: after backoff: %v", code, err)
		}
		if c.backoffStep != 0 {
			t.Fatalf("%d: step = %d", code, c.backoffStep)
		}
	}
	// Retry-After hat Vorrang, wenn größer; Deckel 60 min für die eigene Stufe.
	f := &fakeEURES{status: 429, retry: "600"}
	c, clk, _ := newTestClient(t, f)
	_, _ = c.Contacts(context.Background(), testID)
	if got := c.Snapshot(context.Background()).BackoffUntil.Sub(clk.now()); got != 10*time.Minute {
		t.Fatalf("retry-after = %v", got)
	}
	c.backoffStep = 20
	c.startBackoff("")
	if got := c.backoffUntil.Sub(clk.now()); got != time.Hour {
		t.Fatalf("cap = %v", got)
	}
}

// Sperre oder Captcha: Abbruch statt Umgehung, keine weitere Anfrage.
func TestBlockStopsPath(t *testing.T) {
	cases := []struct {
		name   string
		f      *fakeEURES
		reason string
	}{
		{"403", &fakeEURES{status: 403}, "http_403"},
		{"captcha", &fakeEURES{ctype: "text/html", body: "<html><form id=captcha>Please solve the CAPTCHA</form></html>"}, "captcha"},
		{"html", &fakeEURES{ctype: "text/html", body: "<html>Wartung</html>"}, "not_json"},
	}
	for _, tc := range cases {
		c, clk, _ := newTestClient(t, tc.f)
		if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrBlocked) {
			t.Fatalf("%s: %v", tc.name, err)
		}
		clk.advance(48 * time.Hour)
		if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrBlocked) {
			t.Fatalf("%s: second = %v", tc.name, err)
		}
		if len(tc.f.requests) != 1 {
			t.Fatalf("%s: requests = %d", tc.name, len(tc.f.requests))
		}
		if st := c.Snapshot(context.Background()); !st.Blocked || st.BlockReason != tc.reason {
			t.Fatalf("%s: status = %+v", tc.name, st)
		}
	}
	// 404: kein Block.
	f := &fakeEURES{status: 404}
	c, _, _ := newTestClient(t, f)
	if _, err := c.Contacts(context.Background(), testID); !errors.Is(err, ErrNotFound) {
		t.Fatalf("404 = %v", err)
	}
	if c.Snapshot(context.Background()).Blocked {
		t.Fatal("404 blockiert")
	}
}

// Fehler enthalten keine Stellendaten (Log-Sicherheit).
func TestErrorsCarryNoContent(t *testing.T) {
	f := &fakeEURES{status: 200, body: `{"jvProfiles": "e.musterfrau@arbeitgeber.example"`}
	c, _, _ := newTestClient(t, f)
	_, err := c.Contacts(context.Background(), testID)
	if err == nil || strings.Contains(err.Error(), "@") || strings.Contains(err.Error(), "musterfrau") {
		t.Fatalf("err = %v", err)
	}
}

// Fixtures sind anonymisiert: nur *.example-Adressen, Platzhalternamen.
func TestFixturesAnonymised(t *testing.T) {
	mail := regexp.MustCompile(`[A-Za-z0-9._%+\-]+@([A-Za-z0-9\-.]+)`)
	ents, _ := os.ReadDir("testdata")
	for _, e := range ents {
		b, _ := os.ReadFile("testdata/" + e.Name())
		for _, m := range mail.FindAllStringSubmatch(string(b), -1) {
			if !strings.HasSuffix(m[1], ".example") {
				t.Errorf("%s: %s", e.Name(), m[0])
			}
		}
		if !strings.Contains(string(b), `"familyName"`) && e.Name() != "vacancy_none.json" {
			t.Errorf("%s: Struktur fehlt", e.Name())
		}
	}
}

// Snapshot blockiert nicht, während eine Anfrage den Abstand abwartet.
func TestSnapshotDuringWait(t *testing.T) {
	f := &fakeEURES{body: fixture(t, "vacancy_none.json")}
	c, clk, _ := newTestClient(t, f)
	if _, err := c.Contacts(context.Background(), testID); err != nil {
		t.Fatal(err)
	}
	waiting, release := make(chan struct{}), make(chan struct{})
	c.Sleep = func(ctx context.Context, d time.Duration) error {
		close(waiting)
		<-release
		return clk.sleep(ctx, d)
	}
	done := make(chan error, 1)
	go func() { _, err := c.Contacts(context.Background(), testID); done <- err }()
	<-waiting
	got := make(chan State, 1)
	go func() { got <- c.Snapshot(context.Background()) }()
	select {
	case st := <-got:
		if st.RequestsToday != 1 {
			t.Fatalf("snapshot = %+v", st)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("Snapshot blockiert während des Wartens")
	}
	close(release)
	if err := <-done; err != nil {
		t.Fatal(err)
	}
}

// Verneinte Bewerbungshinweise machen die Ansprechperson nicht zur
// Bewerbungsadresse; widersprüchliche Hinweise: kein Kontakt.
func TestContactsNegatedInstructions(t *testing.T) {
	cases := []struct {
		name, instr string
		contacts    int
		app         bool
	}{
		{"positiv", "Bewerbung per E-Mail.", 1, true},
		{"keine Mail", "Keine Bewerbung per E-Mail, ausschließlich über das Portal.", 1, false},
		{"en", "No applications by email.", 1, false},
		{"nur postalisch", "Bewerbungen ausschließlich postalisch.", 1, false},
		{"widersprüchlich", "Bewerbung per E-Mail. Bewerbungen per E-Mail werden nicht berücksichtigt.", 0, false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			var p Profile
			p.ApplicationInstructions = []string{c.instr}
			p.PersonContacts = make([]struct {
				Communications struct {
					Emails []struct {
						URI string `json:"uri"`
					} `json:"emails"`
				} `json:"communications"`
			}, 1)
			p.PersonContacts[0].Communications.Emails = []struct {
				URI string `json:"uri"`
			}{{URI: "mailto:e.musterfrau@arbeitgeber.example"}}
			got := ContactsFromProfile(p)
			if len(got) != c.contacts || (len(got) == 1 && got[0].IsApplication != c.app) {
				t.Fatalf("got %+v", got)
			}
		})
	}
}
