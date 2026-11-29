package run

import (
	"context"
	"errors"
	"path/filepath"
	"sync/atomic"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// loginSource ist ein Portal mit Anmeldung. Die Schalter simulieren eine
// abgelaufene Sitzung in Suche oder Detail.
type loginSource struct {
	fakeSource
	searchExpired atomic.Bool
	detailExpired atomic.Bool
	pageNoEmail   bool
	searches      atomic.Int32
}

func (l *loginSource) Info() source.Info {
	return source.Info{ID: "arbeitsagentur", Name: "Login-Portal", CanSearch: true, CanEmail: true, NeedsLogin: true}
}
func (l *loginSource) Login() source.LoginSpec {
	return source.LoginSpec{
		URL:              "https://portal.example/login",
		CheckURL:         "https://portal.example/konto",
		LoginURLPrefixes: []string{"https://portal.example/login"},
		LoggedInSelector: "#account",
	}
}
func (l *loginSource) Search(context.Context, source.Query, int) ([]source.Listing, bool, error) {
	l.searches.Add(1)
	if l.searchExpired.Load() {
		return nil, false, source.ErrLoginRequired
	}
	return []source.Listing{{ExternalID: "l1", Title: "Admin", Company: "Firma"}}, true, nil
}
func (l *loginSource) Enrich(context.Context, store.Job) (source.Detail, error) {
	if l.detailExpired.Load() {
		return source.Detail{}, source.ErrLoginRequired
	}
	if l.pageNoEmail {
		return source.Detail{RawJSON: `{}`}, nil
	}
	return source.Detail{RawJSON: `{}`, Contacts: []source.Contact{{Kind: "email", Value: "bewerbung@firma.example", Source: "api", IsApplication: true}}}, nil
}
func (l *loginSource) DetailPage(job store.Job) source.PageSpec {
	if l.pageNoEmail {
		return source.PageSpec{URL: "https://portal.example/job/" + job.ExternalID}
	}
	return source.PageSpec{}
}

// loginBrowser: angemeldet erst, wenn der „Mensch“ loggedIn setzt.
type loginBrowser struct {
	loggedIn bool
	opened   []worker.PortalOpenRequest
	closed   int
}

func (b *loginBrowser) PortalOpen(_ context.Context, req worker.PortalOpenRequest) (worker.PortalStatus, error) {
	b.opened = append(b.opened, req)
	if b.loggedIn {
		return worker.PortalStatus{State: "working", Display: ":7"}, nil
	}
	return worker.PortalStatus{State: "needs_human", Reason: "login", Display: ":7"}, nil
}
func (b *loginBrowser) PortalContinue(context.Context) (worker.PortalStatus, error) {
	if b.loggedIn {
		return worker.PortalStatus{State: "working"}, nil
	}
	return worker.PortalStatus{State: "needs_human", Reason: "login"}, nil
}
func (b *loginBrowser) PortalContacts(context.Context, string, string) ([]worker.PageCandidate, error) {
	return nil, nil
}
func (b *loginBrowser) PortalClose(context.Context) error { b.closed++; return nil }

type loginHandover struct {
	on     bool
	reason string
	starts int
}

func (h *loginHandover) Start(_ int64, reason, _ string) error {
	h.on, h.reason = true, reason
	h.starts++
	return nil
}
func (h *loginHandover) Stop() { h.on, h.reason = false, "" }
func (h *loginHandover) Active() (int64, string, string, bool) {
	return 0, h.reason, "127.0.0.1:1", h.on
}

type loginFixture struct {
	st   *store.Store
	a    *app.App
	r    *Runner
	src  *loginSource
	br   *loginBrowser
	hand *loginHandover
	bp   int64
	run  int64
}

func newLoginFixture(t *testing.T, src *loginSource) *loginFixture {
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
	f := &loginFixture{st: st, src: src, br: &loginBrowser{}, hand: &loginHandover{}}
	reg := source.NewRegistry(src)
	f.a = &app.App{Store: st, DataDir: dir, SecretsPath: sp, Sources: reg, Browser: f.br, Handover: f.hand}
	f.bp, err = f.a.CreateBrowserProfile(ctx, store.BrowserProfile{Name: "P", Locale: "de-DE", Timezone: "Europe/Berlin"})
	if err != nil {
		t.Fatal(err)
	}
	profile, _ := st.CreateSearchProfile(ctx, "arbeitsagentur", "p", `{}`)
	f.run, err = st.CreateRun(ctx, "arbeitsagentur", profile, "search", 0, f.bp)
	if err != nil {
		t.Fatal(err)
	}
	f.r = &Runner{Store: st, App: f.a, Sources: reg}
	return f
}

func (f *loginFixture) session(t *testing.T) string {
	t.Helper()
	ps, err := f.st.PortalSession(context.Background(), "arbeitsagentur", f.bp)
	if err != nil {
		t.Fatal(err)
	}
	return ps.State
}

// Abgelaufene Anmeldung im Detail: Stelle und Lauf pausieren, Login-
// Handover, „fertig“ ohne Login bleibt blockiert, danach Fortsetzen ohne
// zweite Suche.
func TestRunPausesForLoginAndResumes(t *testing.T) {
	ctx := context.Background()
	src := &loginSource{}
	src.detailExpired.Store(true)
	f := newLoginFixture(t, src)

	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatal(err)
	}
	run, _ := f.st.Run(ctx, f.run)
	jobs, _ := f.st.JobsByStatus(ctx, "arbeitsagentur", "needs_login", 10)
	if run.Status != "needs_login" || len(jobs) != 1 || f.session(t) != store.SessionExpired {
		t.Fatalf("run=%s jobs=%d session=%s", run.Status, len(jobs), f.session(t))
	}
	ls, _ := f.a.LoginStatus(ctx)
	if ls.Expired != 1 || ls.WaitingJobs != 1 || ls.WaitingRuns != 1 {
		t.Fatalf("status = %+v", ls)
	}

	res, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user")
	if err != nil || res.State != "handover" || !f.hand.on || f.hand.reason != "login" {
		t.Fatalf("start = %+v %v hand=%+v", res, err, f.hand)
	}
	if req := f.br.opened[len(f.br.opened)-1]; req.URL != "https://portal.example/login" || req.LoggedInSelector != "#account" || len(req.LoginURLPrefixes) != 1 {
		t.Fatalf("open request = %+v", req)
	}
	// Zweiter Start, während der Handover offen ist: Browser belegt.
	if _, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user"); !errors.Is(err, app.ErrBrowserBusy) {
		t.Fatalf("second start: %v", err)
	}
	if res, _ := f.a.ContinueLogin(ctx, "user"); res.State != "still_blocked" {
		t.Fatalf("continue before login = %+v", res)
	}
	f.br.loggedIn = true
	src.detailExpired.Store(false)
	res, err = f.a.ContinueLogin(ctx, "user")
	if err != nil || res.State != "logged_in" || res.ResumedJobs != 1 || len(res.ResumeRunIDs) != 1 || res.ResumeRunIDs[0] != f.run {
		t.Fatalf("continue = %+v %v", res, err)
	}
	if f.hand.on || f.session(t) != store.SessionLoggedIn {
		t.Fatalf("after login: handover=%t session=%s", f.hand.on, f.session(t))
	}
	if _, _, ok := f.a.LoginActive(); ok {
		t.Fatal("login still holds the browser")
	}
	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatal(err)
	}
	run, _ = f.st.Run(ctx, f.run)
	job, _ := f.st.Job(ctx, jobs[0].ID)
	if run.Status != "stopped" || job.Status != "ready" {
		t.Fatalf("after resume run=%s job=%s", run.Status, job.Status)
	}
	if n := src.searches.Load(); n != 1 {
		t.Fatalf("searches = %d, want 1", n)
	}
}

// Abgelaufene Anmeldung schon in der Suche: Lauf pausiert statt zu scheitern.
func TestSearchLoginExpiredPausesRun(t *testing.T) {
	ctx := context.Background()
	src := &loginSource{}
	src.searchExpired.Store(true)
	f := newLoginFixture(t, src)
	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatalf("execute: %v", err)
	}
	run, _ := f.st.Run(ctx, f.run)
	if run.Status != "needs_login" || f.session(t) != store.SessionExpired {
		t.Fatalf("run=%s session=%s", run.Status, f.session(t))
	}
	// Login (Profil ist schon angemeldet) setzt den Lauf fort; die Suche
	// läuft dann, weil sie vorher nicht fertig war.
	f.br.loggedIn = true
	src.searchExpired.Store(false)
	res, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user")
	if err != nil || res.State != "logged_in" || len(res.ResumeRunIDs) != 1 || f.hand.starts != 0 {
		t.Fatalf("start = %+v %v starts=%d", res, err, f.hand.starts)
	}
	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatal(err)
	}
	if n := src.searches.Load(); n != 2 {
		t.Fatalf("searches = %d", n)
	}
}

// DOM-Erkennung im Browserweg: Login-Wand ist needs_login, kein Captcha-
// Handover, und der Worker bekommt die Marker des Providers.
func TestBrowserLoginWallIsNeedsLogin(t *testing.T) {
	ctx := context.Background()
	src := &loginSource{pageNoEmail: true}
	f := newLoginFixture(t, src)
	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatal(err)
	}
	run, _ := f.st.Run(ctx, f.run)
	jobs, _ := f.st.JobsByStatus(ctx, "arbeitsagentur", "needs_login", 10)
	if run.Status != "needs_login" || len(jobs) != 1 || f.hand.starts != 0 {
		t.Fatalf("run=%s jobs=%d handover starts=%d", run.Status, len(jobs), f.hand.starts)
	}
	if req := f.br.opened[0]; req.LoggedInSelector != "#account" {
		t.Fatalf("markers missing: %+v", req)
	}
	if f.a.PortalHolder() != 0 {
		t.Fatal("browser not released")
	}
}

func TestCheckLoginAndGuards(t *testing.T) {
	ctx := context.Background()
	f := newLoginFixture(t, &loginSource{})
	res, err := f.a.CheckLogin(ctx, "arbeitsagentur", f.bp, "user")
	if err != nil || res.State != "expired" || f.session(t) != store.SessionExpired {
		t.Fatalf("check not logged in = %+v %v", res, err)
	}
	if f.br.opened[0].URL != "https://portal.example/konto" {
		t.Fatalf("check url = %s", f.br.opened[0].URL)
	}
	f.br.loggedIn = true
	if res, _ := f.a.CheckLogin(ctx, "arbeitsagentur", f.bp, "user"); res.State != "logged_in" || f.session(t) != store.SessionLoggedIn {
		t.Fatalf("check logged in = %+v", res)
	}
	// Headless: kein Handover, Browser wieder frei.
	f.br.loggedIn = false
	f.a.Headless = true
	if _, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user"); !errors.Is(err, app.ErrHeadless) {
		t.Fatalf("headless: %v", err)
	}
	if _, _, ok := f.a.LoginActive(); ok {
		t.Fatal("headless start holds the browser")
	}
	if _, err := f.a.ContinueLogin(ctx, "user"); !errors.Is(err, app.ErrNoLoginActive) {
		t.Fatalf("continue without login: %v", err)
	}
}

func TestLoginOnPortalWithoutLogin(t *testing.T) {
	ctx := context.Background()
	f := newLoginFixture(t, &loginSource{})
	f.a.Sources = source.NewRegistry(fakeSource{})
	if _, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user"); !errors.Is(err, app.ErrNoLogin) {
		t.Fatalf("start on portal without login: %v", err)
	}
	ls, err := f.a.LoginStatus(ctx)
	if err != nil || len(ls.Sessions) != 0 {
		t.Fatalf("status = %+v %v", ls, err)
	}
}
