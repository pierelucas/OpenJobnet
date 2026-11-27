package app

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

type EnqueueResult struct {
	JobID         int64  `json:"job_id"`
	ApplicationID int64  `json:"application_id,omitempty"`
	Error         string `json:"error,omitempty"`
}

func (a *App) Enqueue(ctx context.Context, jobIDs []int64, accountID int64, actor, sessionID string) ([]EnqueueResult, error) {
	if len(jobIDs) == 0 {
		return nil, fmt.Errorf("keine Stellen ausgewählt")
	}
	now := time.Now()
	out := make([]EnqueueResult, 0, len(jobIDs))
	for _, id := range jobIDs {
		appID, err := a.Store.EnqueueJob(ctx, id, accountID, now)
		if err != nil {
			out = append(out, EnqueueResult{JobID: id, Error: err.Error()})
			continue
		}
		out = append(out, EnqueueResult{JobID: id, ApplicationID: appID})
	}
	return out, nil
}

func (a *App) QueueStatus(ctx context.Context, accountID int64) (store.QueueStatus, error) {
	return a.Store.QueueStatus(ctx, accountID, time.Now())
}

func (a *App) ClaimNext(ctx context.Context, accountID int64) (*store.Claim, error) {
	return a.Store.ClaimNext(ctx, accountID, time.Now())
}

func (a *App) MarkSent(ctx context.Context, id int64, messageID, providerID string) error {
	return a.Store.MarkSent(ctx, id, messageID, providerID, time.Now())
}

func (a *App) MarkFailed(ctx context.Context, id int64, reason string) error {
	return a.Store.MarkFailed(ctx, id, reason, time.Now())
}

func (a *App) MarkUncertain(ctx context.Context, id int64, reason string) error {
	return a.Store.MarkUncertain(ctx, id, reason, time.Now())
}

func (a *App) Recover(ctx context.Context) error {
	return a.Store.Recover(ctx, time.Now())
}

var errNoAccount = errors.New("account_missing")
