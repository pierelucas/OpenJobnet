package app

import (
	"context"
	"errors"
	"path/filepath"
	"sync"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// fakeProvider liefert je refnr ein vorbereitetes Detail.
type fakeProvider struct {
	details map[string]source.Detail
	err     error
}

func (f *fakeProvider) ID() string { return "arbeitsagentur" }
func (f *fakeProvider) Info() source.Info {
	return source.Info{ID: "arbeitsagentur", Name: "Fake"}
}
func (f *fakeProvider) ParseQuery(string) (source.Query, error) {
	return source.Query{MaxPages: 1}, nil
}
func (f *fakeProvider) Search(context.Context, source.Query, int) ([]source.Listing, bool, error) {
	return nil, true, nil
}
func (f *fakeProvider) Enrich(_ context.Context, job store.Job) (source.Detail, error) {
	if f.err != nil {
		return source.Detail{}, f.err
	}
	return f.details[job.ExternalID], nil
}
func (f *fakeProvider) DetailPage(job store.Job) source.PageSpec {
	return source.PageSpec{URL: "https://portal.example/" + job.ExternalID, ContactSelector: "#k", ContactHeading: "Informationen zur Bewerbung"}
}
func (f *fakeProvider) ContactsFromPage(c []source.PageCandidate) []source.Contact {
	return source.ContactsFromCandidates(c, "page")
}

type fakeBrowser struct {
	mu        sync.Mutex
	openState worker.PortalStatus
	contState []worker.PortalStatus
	cands     []worker.PageCandidate
	opened    []worker.PortalOpenRequest
	closed    int
	openErr   error
}

func (b *fakeBrowser) PortalOpen(_ context.Context, req worker.PortalOpenRequest) (worker.PortalStatus, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.opened = append(b.opened, req)
	return b.openState, b.openErr
}
func (b *fakeBrowser) PortalContinue(context.Context) (worker.PortalStatus, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	st := b.contState[0]
	b.contState = b.contState[1:]
	return st, nil
}
func (b *fakeBrowser) PortalContacts(context.Context, string, string) ([]worker.PageCandidate, error) {
	return b.cands, nil
}
func (b *fakeBrowser) PortalClose(context.Context) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.closed++
	return nil
}

type fakeHandover struct {
	started []string
	stopped int
	active  int64
}

func (h *fakeHandover) Start(jobID int64, reason, display string) error {
	h.started = append(h.started, reason+"@"+display)
	h.active = jobID
	return nil
}
func (h *fakeHandover) Stop() { h.stopped++; h.active = 0 }
func (h *fakeHandover) Active() (int64, string, string, bool) {
	return h.active, "", "", h.active != 0
}

type enrichEnv struct {
	ctx     context.Context
	st      *store.Store
	app     *App
	prov    *fakeProvider
	browser *fakeBrowser
	hand    *fakeHandover
}

func newEnrichEnv(t *testing.T) *enrichEnv {
	t.Helper()
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	sp := filepath.Join(dir, "secrets.json")
	if err := secret.Ensure(sp); err != nil {
		t.Fatal(err)
	}
	prov := &fakeProvider{details: map[string]source.Detail{}}
	e := &enrichEnv{ctx: ctx, st: st, prov: prov, browser: &fakeBrowser{}, hand: &fakeHandover{}}
	e.app = &App{Store: st, DataDir: dir, SecretsPath: sp, Sources: source.NewRegistry(prov), Browser: e.browser, Handover: e.hand}
	return e
}

func (e *enrichEnv) job(t *testing.T, ref, extURL string) int64 {
	t.Helper()
	id, err := e.st.InsertJob(e.ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: ref, Title: "Admin", ExternalURL: extURL})
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func (e *enrichEnv) profile(t *testing.T) int64 {
	t.Helper()
	id, err := e.app.CreateBrowserProfile(e.ctx, store.BrowserProfile{Name: "BA", Locale: "de-DE", Timezone: "Europe/Berlin", Humanize: true})
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func (e *enrichEnv) status(t *testing.T, id int64) store.Job {
	t.Helper()
	j, err := e.st.Job(e.ctx, id)
	if err != nil {
		t.Fatal(err)
	}
	return j
}

func TestEnrichJSONEmailMakesJobReady(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	e.prov.details["r1"] = source.Detail{RawJSON: `{"x":1}`, Contacts: []source.Contact{{Kind: "email", Value: "jobs@firma.example", Source: "api", IsApplication: true}}}
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)})
	if err != nil {
		t.Fatal(err)
	}
	if res.Status != "ready" || res.Channel != "email" || res.Email != "jobs@firma.example" {
		t.Fatalf("res = %+v", res)
	}
	if len(e.browser.opened) != 0 {
		t.Fatal("browser opened although JSON had an address")
	}
	ev, _ := e.st.Events(e.ctx, "job", id)
	if len(ev) != 2 || ev[0].FromStatus != "found" || ev[0].ToStatus != "enriched" || ev[1].ToStatus != "ready" {
		t.Fatalf("events = %+v", ev)
	}
	if j := e.status(t, id); j.DetailJSON != `{"x":1}` {
		t.Fatalf("detail not stored: %+v", j)
	}
}

func TestEnrichWithoutAddressOrBrowserIsNeedsContact(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	e.prov.details["r1"] = source.Detail{Contacts: []source.Contact{{Kind: "email", Value: "info@firma.example", Source: "api"}}}
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{})
	if err != nil || res.Status != "needs_contact" {
		t.Fatalf("res = %+v, %v", res, err)
	}
	// Erneut mit Browser-Profil: needs_contact darf noch einmal versucht werden.
	e.browser.openState = worker.PortalStatus{State: "working"}
	e.browser.cands = []worker.PageCandidate{{Email: "bewerbung@firma.example", Context: "Informationen zur Bewerbung"}}
	res, err = e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)})
	if err != nil || res.Status != "ready" || res.Email != "bewerbung@firma.example" {
		t.Fatalf("retry = %+v, %v", res, err)
	}
	cs, _ := e.st.Contacts(e.ctx, id)
	for _, c := range cs {
		if c.IsApplication && c.Source != "page" {
			t.Fatalf("contact = %+v", c)
		}
	}
	if e.browser.closed != 1 {
		t.Fatalf("closed = %d", e.browser.closed)
	}
}

func TestEnrichExternalURLIsPortalChannel(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	e.prov.details["r1"] = source.Detail{ExternalURL: "https://ats.example/1"}
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{})
	if err != nil || res.Status != "ready" || res.Channel != "portal" {
		t.Fatalf("res = %+v, %v", res, err)
	}
}

func TestCaptchaStartsHandoverAndContinueResumes(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	other := e.job(t, "r2", "")
	pid := e.profile(t)
	sp, _ := e.st.CreateSearchProfile(e.ctx, "arbeitsagentur", "p", `{}`)
	runID, err := e.st.CreateRun(e.ctx, "arbeitsagentur", sp, "search", 0, pid)
	if err != nil {
		t.Fatal(err)
	}
	e.browser.openState = worker.PortalStatus{State: "needs_human", Reason: "captcha", Display: ":42"}

	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: pid, RunID: runID})
	if err != nil {
		t.Fatal(err)
	}
	if res.Status != "needs_human" || res.Handover != "/handover/1" {
		t.Fatalf("res = %+v", res)
	}
	if len(e.hand.started) != 1 || e.hand.started[0] != "captcha@:42" || e.hand.active != id {
		t.Fatalf("handover = %+v", e.hand)
	}
	if r, _ := e.st.Run(e.ctx, runID); r.Status != "needs_human" {
		t.Fatalf("run = %s", r.Status)
	}
	if e.browser.opened[0].URL != "https://portal.example/r1" || e.browser.opened[0].ProfileDir == "" {
		t.Fatalf("open = %+v", e.browser.opened[0])
	}

	// Eine zweite Stelle wartet auf die Sperre.
	if _, err := e.app.EnrichJob(e.ctx, other, EnrichOptions{BrowserProfileID: pid}); !errors.Is(err, ErrBrowserBusy) {
		t.Fatalf("second = %v", err)
	}
	if j := e.status(t, other); j.Status != "found" {
		t.Fatalf("other = %s", j.Status)
	}
	// Profil in Benutzung kann nicht gelöscht werden.
	if err := e.app.DeleteBrowserProfile(e.ctx, pid); !errors.Is(err, store.ErrInUse) {
		t.Fatalf("delete busy profile: %v", err)
	}

	// Weiter, aber noch blockiert: VNC bleibt.
	e.browser.contState = []worker.PortalStatus{{State: "needs_human", Reason: "captcha"}, {State: "working"}}
	cr, err := e.app.ContinueHandover(e.ctx, id, "user")
	if err != nil || cr.State != "still_blocked" || e.hand.stopped != 0 {
		t.Fatalf("still blocked = %+v, %v, stopped=%d", cr, err, e.hand.stopped)
	}
	if _, err := e.app.ContinueHandover(e.ctx, other, "user"); !errors.Is(err, ErrNoHandover) {
		t.Fatalf("wrong job: %v", err)
	}

	e.browser.cands = []worker.PageCandidate{
		{Email: "info@firma.example", Context: "Bei Fragen"},
		{Email: "bewerbung@firma.example", Context: "Informationen zur Bewerbung\nE-Mail:", Mailto: true},
	}
	cr, err = e.app.ContinueHandover(e.ctx, id, "user")
	if err != nil {
		t.Fatal(err)
	}
	if cr.State != "cleared" || cr.JobStatus != "ready" || cr.ResumeRunID != runID {
		t.Fatalf("cleared = %+v", cr)
	}
	if e.hand.stopped != 1 || e.browser.closed != 1 || e.app.PortalHolder() != 0 {
		t.Fatalf("stopped=%d closed=%d holder=%d", e.hand.stopped, e.browser.closed, e.app.PortalHolder())
	}
	if r, _ := e.st.Run(e.ctx, runID); r.Status != "running" {
		t.Fatalf("run = %s", r.Status)
	}
	email, _ := e.st.ApplicationEmail(e.ctx, id)
	if email != "bewerbung@firma.example" {
		t.Fatalf("email = %q", email)
	}
	ev, _ := e.st.Events(e.ctx, "job", id)
	want := []string{"needs_human", "enriched", "ready"}
	if len(ev) != len(want) {
		t.Fatalf("events = %+v", ev)
	}
	for i, w := range want {
		if ev[i].ToStatus != w {
			t.Fatalf("event %d = %s want %s", i, ev[i].ToStatus, w)
		}
	}
}

func TestHeadlessDoesNotStartHandover(t *testing.T) {
	e := newEnrichEnv(t)
	e.app.Headless = true
	id := e.job(t, "r1", "")
	e.browser.openState = worker.PortalStatus{State: "needs_human", Reason: "login", Display: ":1"}
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)})
	if err != nil || res.Status != "needs_human" {
		t.Fatalf("res = %+v, %v", res, err)
	}
	if len(e.hand.started) != 0 {
		t.Fatal("handover started under --headless")
	}
}

func TestBrowserFailureFallsBackToChannelChoice(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	e.browser.openErr = worker.ErrUnavailable
	res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)})
	if err != nil || res.Status != "needs_contact" || e.app.PortalHolder() != 0 {
		t.Fatalf("res = %+v, %v", res, err)
	}
}

func TestEnrichDetailErrorKeepsFound(t *testing.T) {
	e := newEnrichEnv(t)
	id := e.job(t, "r1", "")
	e.prov.err = errors.New("HTTP 403")
	if _, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{}); err == nil {
		t.Fatal("error swallowed")
	}
	if j := e.status(t, id); j.Status != "found" {
		t.Fatalf("status = %s", j.Status)
	}
}

func TestClassifyAndEnrichLeaveFinalStatesAlone(t *testing.T) {
	e := newEnrichEnv(t)
	for _, st := range []string{"blocked", "skipped", "ready", "needs_human"} {
		id, err := e.st.InsertJob(e.ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: st, Status: st})
		if err != nil {
			t.Fatal(err)
		}
		if got, err := e.app.ClassifyJob(e.ctx, id); err != nil || got != st {
			t.Fatalf("classify %s = %s, %v", st, got, err)
		}
		if res, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{}); err != nil || res.Status != st {
			t.Fatalf("enrich %s = %+v, %v", st, res, err)
		}
	}
}
