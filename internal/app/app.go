package app

import (
	"context"

	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// App ist die gemeinsame Schicht für HTTP, MCP und Runs. Die Adapter
// enthalten keine Geschäftslogik.
type App struct {
	Store       *store.Store
	DataDir     string
	SecretsPath string
	TokenPath   string
	Renderer    *document.Renderer
	LLM         *document.LLM
}

func New(st *store.Store) *App {
	return &App{Store: st}
}

func (a *App) Transition(ctx context.Context, entity string, id int64, from, to, reason, actor, sessionID string) error {
	return a.Store.Transition(ctx, entity, id, from, to, reason, actor, sessionID)
}
