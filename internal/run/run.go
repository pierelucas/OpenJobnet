package run

import (
	"context"
	"errors"
	"log"
	"sync"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type Queue interface {
	SendOnce(ctx context.Context, accountID int64) (bool, error)
}

// Runner führt einen Lauf aus: Suche, Anreicherung, Erzeugen, bei Full Auto
// Senden. Das Portal kommt aus der Registry nach run.portal_id.
type Runner struct {
	Store   *store.Store
	App     *app.App
	Sources *source.Registry
	Queue   Queue
	Log     *log.Logger

	mu       sync.Mutex
	active   map[int64]bool // Lauf-IDs, die gerade ausgeführt werden
	searched map[int64]bool // Läufe, deren Suche in diesem Prozess fertig ist
}

var errStop = errors.New("run stopped")

// ErrAlreadyExecuting heißt: derselbe Lauf wird schon ausgeführt.
var ErrAlreadyExecuting = errors.New("run already executing")

// enrichBatch begrenzt die Anreicherung je Durchgang. Jede Stelle ist ein
// Detail-Request an das Portal; der Adapter hält den Mindestabstand.
const enrichBatch = 100

func (r *Runner) begin(runID int64) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.active == nil {
		r.active = map[int64]bool{}
		r.searched = map[int64]bool{}
	}
	if r.active[runID] {
		return false
	}
	r.active[runID] = true
	return true
}

func (r *Runner) end(runID int64) {
	r.mu.Lock()
	defer r.mu.Unlock()
	delete(r.active, runID)
}

func (r *Runner) markSearched(runID int64) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.searched[runID] = true
}

func (r *Runner) wasSearched(runID int64) bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.searched[runID]
}

// Execute läuft, bis der Lauf fertig ist, pausiert, gestoppt wird oder auf
// `needs_human` bzw. `needs_login` trifft. Ein Fortsetzen nach „Weiter“ ruft Execute erneut auf;
// die Suche wird dann nicht wiederholt.
func (r *Runner) Execute(ctx context.Context, runID int64) error {
	if !r.begin(runID) {
		return ErrAlreadyExecuting
	}
	defer r.end(runID)

	run, err := r.Store.Run(ctx, runID)
	if err != nil {
		return err
	}
	// Ausgeschaltetes Portal (§4.1): nichts beginnt, der Lauf pausiert.
	if err := r.portalGate(ctx, run); err != nil {
		return err
	}
	prov, err := r.Sources.Get(run.PortalID)
	if err != nil {
		return r.fail(ctx, runID, "portal: "+err.Error())
	}
	profile, err := r.Store.SearchProfile(ctx, run.SearchProfileID)
	if err != nil {
		return r.fail(ctx, runID, "profile: "+err.Error())
	}
	q, err := prov.ParseQuery(profile.QueryJSON)
	if err != nil {
		return r.fail(ctx, runID, "query: "+err.Error())
	}

	if !r.wasSearched(runID) {
		if stop, err := r.search(ctx, run, prov, q); err != nil || stop {
			return err
		}
		r.markSearched(runID)
	}

	if stop, err := r.enrich(ctx, run); err != nil || stop {
		return err
	}

	if run.Mode == "generate" || run.Mode == "full_auto" {
		if stop, err := r.generate(ctx, run); err != nil || stop {
			return err
		}
	}

	_ = r.Store.Transition(ctx, "run", runID, "running", "stopped", "done", "daemon", "")
	return nil
}

func (r *Runner) search(ctx context.Context, run store.Run, prov source.Provider, q source.Query) (bool, error) {
	for page := 1; page <= q.MaxPages; page++ {
		if err := r.check(ctx, run.ID); err != nil {
			return true, nil
		}
		list, done, err := prov.Search(ctx, q, page)
		if errors.Is(err, source.ErrLoginRequired) {
			// Anmeldung abgelaufen: pausieren, nicht fehlschlagen. Nach dem
			// Login-Handover setzt die App den Lauf fort.
			r.App.MarkLoginExpired(ctx, run.PortalID, run.BrowserProfileID, "search")
			_ = r.Store.Transition(ctx, "run", run.ID, "running", "needs_login", "search: login_expired", "daemon", "")
			return true, nil
		}
		if errors.Is(err, source.ErrNeedsHuman) {
			_ = r.Store.Transition(ctx, "run", run.ID, "running", "needs_human", "source", "daemon", "")
			return true, nil
		}
		if err != nil {
			return true, r.fail(ctx, run.ID, "search: "+err.Error())
		}
		for _, l := range list {
			if err := r.check(ctx, run.ID); err != nil {
				return true, nil
			}
			if _, _, err := r.Store.UpsertJob(ctx, store.Job{
				PortalID:    run.PortalID,
				ExternalID:  l.ExternalID,
				Title:       l.Title,
				Company:     l.Company,
				Location:    l.Location,
				URL:         l.URL,
				ExternalURL: l.ExternalURL,
				RawJSON:     l.RawJSON,
				Status:      "found",
			}); err != nil {
				r.logf("upsert %s: %v", l.ExternalID, err)
			}
		}
		if done {
			break
		}
	}
	return false, nil
}

// enrich reichert alle `found` Stellen des Portals an. Trifft eine Stelle auf
// eine Sicherheitsabfrage, steht der Lauf auf `needs_human` und Execute endet.
func (r *Runner) enrich(ctx context.Context, run store.Run) (bool, error) {
	jobs, err := r.Store.JobsByStatus(ctx, run.PortalID, "found", enrichBatch)
	if err != nil {
		return true, r.fail(ctx, run.ID, "jobs: "+err.Error())
	}
	for _, job := range jobs {
		if err := r.check(ctx, run.ID); err != nil {
			return true, nil
		}
		res, err := r.App.EnrichJob(ctx, job.ID, app.EnrichOptions{
			BrowserProfileID: run.BrowserProfileID,
			RunID:            run.ID,
			Actor:            "daemon",
		})
		if errors.Is(err, app.ErrBrowserBusy) {
			r.logf("enrich %d: browser busy", job.ID)
			continue
		}
		if err != nil {
			r.logf("enrich %d: %v", job.ID, err)
			continue
		}
		if res.Status == "needs_human" || res.Status == "needs_login" {
			return true, nil
		}
	}
	return false, nil
}

func (r *Runner) generate(ctx context.Context, run store.Run) (bool, error) {
	jobs, err := r.Store.JobsReadyForGenerate(ctx, run.PortalID)
	if err != nil {
		return true, r.fail(ctx, run.ID, "jobs: "+err.Error())
	}
	for _, job := range jobs {
		if err := r.check(ctx, run.ID); err != nil {
			return true, nil
		}
		_, err := r.App.Generate(ctx, job.ID, "daemon", "")
		if err != nil && !errors.Is(err, app.ErrAlreadyApplied) {
			r.logf("generate %d: %v", job.ID, err)
			continue
		}
		if run.Mode == "full_auto" && err == nil && run.SMTPAccountID != 0 {
			if _, err := r.App.Enqueue(ctx, []int64{job.ID}, run.SMTPAccountID, "daemon", ""); err != nil {
				r.logf("enqueue %d: %v", job.ID, err)
				continue
			}
			if r.Queue != nil {
				if _, err := r.Queue.SendOnce(ctx, run.SMTPAccountID); err != nil {
					r.logf("send %d: %v", job.ID, err)
				}
			}
		}
	}
	return false, nil
}

func (r *Runner) check(ctx context.Context, runID int64) error {
	run, err := r.Store.Run(ctx, runID)
	if err != nil {
		return err
	}
	if run.Status != "running" {
		return errStop
	}
	if err := r.portalGate(ctx, run); err != nil {
		return errStop
	}
	return nil
}

// portalGate pausiert einen laufenden Lauf, dessen Portal ausgeschaltet ist.
func (r *Runner) portalGate(ctx context.Context, run store.Run) error {
	err := r.App.RequirePortalEnabled(ctx, run.PortalID)
	if err == nil {
		return nil
	}
	if errors.Is(err, app.ErrPortalDisabled) && run.Status == "running" {
		_ = r.Store.Transition(ctx, "run", run.ID, "running", "paused", "portal_disabled", "daemon", "")
	}
	r.logf("run %d: %v", run.ID, err)
	return err
}

func (r *Runner) fail(ctx context.Context, runID int64, reason string) error {
	r.logf("run %d: %s", runID, reason)
	_ = r.Store.Transition(ctx, "run", runID, "running", "stopped", reason, "daemon", "")
	return errors.New(reason)
}

func (r *Runner) logf(format string, args ...any) {
	if r.Log != nil {
		r.Log.Printf(format, args...)
	}
}
