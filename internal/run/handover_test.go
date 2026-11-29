package run

import (
	"context"
	"path/filepath"
	"sync/atomic"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// countingSource findet eine Stelle ohne Adresse in der API.
type countingSource struct {
	fakeSource
	searches atomic.Int32
}

func (c *countingSource) Search(context.Context, source.Query, int) ([]source.Listing, bool, error) {
	c.searches.Add(1)
	return []source.Listing{{ExternalID: "r1", Title: "Admin", Company: "Firma"}}, true, nil
}
func (c *countingSource) Enrich(context.Context, store.Job) (source.Detail, error) {
	return source.Detail{RawJSON: `{}`}, nil
}
func (c *countingSource) DetailPage(job store.Job) source.PageSpec {
	return source.PageSpec{URL: "https://portal.example/" + job.ExternalID}
}
func (c *countingSource) ContactsFromPage(cs []source.PageCandidate) []source.Contact {
	return source.ContactsFromCandidates(cs, "page")
}

type captchaBrowser struct{ continued int }

func (b *captchaBrowser) PortalOpen(context.Context, worker.PortalOpenRequest) (worker.PortalStatus, error) {
	return worker.PortalStatus{State: "needs_human", Reason: "captcha", Display: ":9"}, nil
}
func (b *captchaBrowser) PortalContinue(context.Context) (worker.PortalStatus, error) {
	b.continued++
	return worker.PortalStatus{State: "working"}, nil
}
func (b *captchaBrowser) PortalContacts(context.Context, string, string) ([]worker.PageCandidate, error) {
	return []worker.PageCandidate{{Email: "bewerbung@firma.example", Context: "Informationen zur Bewerbung"}}, nil
}
func (b *captchaBrowser) PortalClose(context.Context) error { return nil }

type recHandover struct{ job int64 }

func (h *recHandover) Start(job int64, _, _ string) error { h.job = job; return nil }
func (h *recHandover) Stop()                              { h.job = 0 }
func (h *recHandover) Active() (int64, string, string, bool) {
	return h.job, "", "", h.job != 0
}

// TestRunPausesForHandoverAndResumes: Captcha im Worker → Lauf und Stelle
// needs_human, Handover gestartet; „Weiter“ → Stelle ready, Lauf läuft weiter
// ohne zweite Suche und endet.
func TestRunPausesForHandoverAndResumes(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	sp := filepath.Join(dir, "secrets.json")
	if err := secret.Ensure(sp); err != nil {
		t.Fatal(err)
	}
	src := &countingSource{}
	reg := source.NewRegistry(src)
	hand := &recHandover{}
	a := &app.App{Store: st, DataDir: dir, SecretsPath: sp, Sources: reg, Browser: &captchaBrowser{}, Handover: hand}
	bp, err := a.CreateBrowserProfile(ctx, store.BrowserProfile{Name: "BA", Locale: "de-DE", Timezone: "Europe/Berlin"})
	if err != nil {
		t.Fatal(err)
	}
	profile, _ := st.CreateSearchProfile(ctx, "arbeitsagentur", "p", `{}`)
	runID, err := st.CreateRun(ctx, "arbeitsagentur", profile, "search", 0, bp)
	if err != nil {
		t.Fatal(err)
	}
	r := &Runner{Store: st, App: a, Sources: reg}

	if err := r.Execute(ctx, runID); err != nil {
		t.Fatal(err)
	}
	run, _ := st.Run(ctx, runID)
	if run.Status != "needs_human" || hand.job == 0 {
		t.Fatalf("run = %s, handover job = %d", run.Status, hand.job)
	}
	job, _ := st.Job(ctx, hand.job)
	if job.Status != "needs_human" {
		t.Fatalf("job = %s", job.Status)
	}

	res, err := a.ContinueHandover(ctx, job.ID, "user")
	if err != nil || res.State != "cleared" || res.ResumeRunID != runID {
		t.Fatalf("continue = %+v, %v", res, err)
	}
	if err := r.Execute(ctx, runID); err != nil {
		t.Fatal(err)
	}
	run, _ = st.Run(ctx, runID)
	job, _ = st.Job(ctx, job.ID)
	if run.Status != "stopped" || job.Status != "ready" || job.Channel != "email" {
		t.Fatalf("run = %s, job = %s/%s", run.Status, job.Status, job.Channel)
	}
	if n := src.searches.Load(); n != 1 {
		t.Fatalf("searches = %d, want 1", n)
	}
}
