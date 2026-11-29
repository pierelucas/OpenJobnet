package app

import (
	"context"
	"log"

	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// PortalBrowser ist der Portalweg des Workers (§9.1).
type PortalBrowser interface {
	PortalOpen(ctx context.Context, req worker.PortalOpenRequest) (worker.PortalStatus, error)
	PortalContinue(ctx context.Context) (worker.PortalStatus, error)
	PortalContacts(ctx context.Context, selector, heading string) ([]worker.PageCandidate, error)
	PortalClose(ctx context.Context) error
}

// Handover startet und beendet die VNC-Vermittlung (§9.3).
type Handover interface {
	Start(jobID int64, reason, display string) error
	Stop()
	Active() (jobID int64, reason, target string, ok bool)
}

// App ist die gemeinsame Schicht für HTTP, MCP und Runs. Die Adapter
// enthalten keine Geschäftslogik.
type App struct {
	Store       *store.Store
	DataDir     string
	SecretsPath string
	TokenPath   string // MCP-/API-Bearer
	UITokenPath string // Login der Control-UI
	Renderer    *document.Renderer
	LLM         *document.LLM

	// Sources ist das Portal-Register. Ohne Eintrag kein Portal.
	Sources *source.Registry
	// Browser ist der Portalweg des Workers. Nil heißt: kein Browser.
	Browser PortalBrowser
	// Handover vermittelt VNC. Nil oder Headless heißt: kein Handover.
	Handover Handover
	// EURES ist der Kontaktweg für BA-Stellen (§6.4). Nil heißt: aus.
	EURES    EURESPath
	Headless bool
	Log      *log.Logger

	portal portalState
}

func New(st *store.Store) *App {
	return &App{Store: st}
}

func (a *App) Transition(ctx context.Context, entity string, id int64, from, to, reason, actor, sessionID string) error {
	return a.Store.Transition(ctx, entity, id, from, to, reason, actor, sessionID)
}

func (a *App) logf(format string, args ...any) {
	if a.Log != nil {
		a.Log.Printf(format, args...)
	}
}
