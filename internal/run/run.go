package run

import (
	"context"
	"encoding/json"
	"errors"
	"log"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type Queue interface {
	SendOnce(ctx context.Context, accountID int64) (bool, error)
}

type Runner struct {
	Store  *store.Store
	App    *app.App
	Source source.Source
	Queue  Queue
	Log    *log.Logger
}

type queryJSON struct {
	Was       string `json:"was"`
	Wo        string `json:"wo"`
	UmkreisKM int    `json:"umkreis_km"`
	Size      int    `json:"size"`
	MaxPages  int    `json:"max_pages"`
}

var errStop = errors.New("run stopped")

func (r *Runner) Execute(ctx context.Context, runID int64) error {
	run, err := r.Store.Run(ctx, runID)
	if err != nil {
		return err
	}
	profile, err := r.Store.SearchProfile(ctx, run.SearchProfileID)
	if err != nil {
		return r.fail(ctx, runID, "profile: "+err.Error())
	}
	var q queryJSON
	if err := json.Unmarshal([]byte(profile.QueryJSON), &q); err != nil {
		return r.fail(ctx, runID, "query: "+err.Error())
	}
	if q.MaxPages <= 0 {
		q.MaxPages = 3
	}
	if q.Size <= 0 {
		q.Size = 25
	}

	for page := 1; page <= q.MaxPages; page++ {
		if err := r.check(ctx, runID); err != nil {
			return nil
		}
		list, done, err := r.Source.Search(ctx, source.Query{
			Was: q.Was, Wo: q.Wo, UmkreisKM: q.UmkreisKM, Size: q.Size, MaxPages: q.MaxPages,
		}, page)
		if errors.Is(err, source.ErrNeedsHuman) {
			_ = r.Store.Transition(ctx, "run", runID, "running", "needs_human", "source", "daemon", "")
			return nil
		}
		if err != nil {
			return r.fail(ctx, runID, "search: "+err.Error())
		}
		for _, l := range list {
			if err := r.check(ctx, runID); err != nil {
				return nil
			}
			jobID, _, err := r.Store.UpsertJob(ctx, store.Job{
				PortalID:    run.PortalID,
				ExternalID:  l.ExternalID,
				Title:       l.Title,
				Company:     l.Company,
				Location:    l.Location,
				URL:         l.URL,
				ExternalURL: l.ExternalURL,
				RawJSON:     l.RawJSON,
				Status:      "found",
			})
			if err != nil {
				r.logf("upsert %s: %v", l.ExternalID, err)
				continue
			}
			if _, err := r.App.ClassifyJob(ctx, jobID); err != nil {
				r.logf("classify %d: %v", jobID, err)
			}
		}
		if done {
			break
		}
	}

	if run.Mode == "generate" || run.Mode == "full_auto" {
		jobs, err := r.Store.JobsReadyForGenerate(ctx, run.PortalID)
		if err != nil {
			return r.fail(ctx, runID, "jobs: "+err.Error())
		}
		for _, job := range jobs {
			if err := r.check(ctx, runID); err != nil {
				return nil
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
	}

	_ = r.Store.Transition(ctx, "run", runID, "running", "stopped", "done", "daemon", "")
	return nil
}

func (r *Runner) check(ctx context.Context, runID int64) error {
	run, err := r.Store.Run(ctx, runID)
	if err != nil {
		return err
	}
	if run.Status != "running" {
		return errStop
	}
	return nil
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
