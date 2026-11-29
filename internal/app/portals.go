package app

import (
	"context"
	"errors"
	"fmt"
	"strings"
)

// ErrPortalDisabled heißt: das Portal ist unter /portals ausgeschaltet
// (§4.1 `enabled`). Ein ausgeschaltetes Portal startet keine Läufe, setzt
// keinen Lauf fort, reichert keine Stelle an und öffnet keinen Browser.
var ErrPortalDisabled = errors.New("portal_disabled")

func portalDisabledErr(portalID string) error {
	return fmt.Errorf("%w: Portal %q ist ausgeschaltet; unter /portals einschalten", ErrPortalDisabled, portalID)
}

// RequirePortalEnabled ist der gemeinsame Riegel für API, UI, MCP und Worker.
func (a *App) RequirePortalEnabled(ctx context.Context, portalID string) error {
	on, err := a.Store.PortalEnabled(ctx, portalID)
	if err != nil {
		return err
	}
	if !on {
		return portalDisabledErr(portalID)
	}
	return nil
}

// RequireRunPortalEnabled prüft das Portal eines bestehenden Laufs (Fortsetzen).
func (a *App) RequireRunPortalEnabled(ctx context.Context, runID int64) error {
	run, err := a.Store.Run(ctx, runID)
	if err != nil {
		return err
	}
	return a.RequirePortalEnabled(ctx, run.PortalID)
}

// SetPortalEnabled schaltet ein Portal. Beim Ausschalten wird ein laufender
// Lauf dieses Portals pausiert (Grund `portal_disabled`) und eine offene
// Browser-Sitzung des Portals (Handover oder Login) beendet. Nur aus der
// UI-Sitzung aufrufen (httpapi: uiOnly).
func (a *App) SetPortalEnabled(ctx context.Context, portalID string, enabled bool, actor string) error {
	actor = normActor(actor)
	portalID = strings.TrimSpace(portalID)
	if _, err := a.Store.SetPortalEnabled(ctx, portalID, enabled, actor); err != nil {
		return err
	}
	if enabled {
		return nil
	}
	if run, ok, err := a.Store.ActiveRun(ctx); err == nil && ok && run.PortalID == portalID && run.Status == "running" {
		if err := a.Store.Transition(ctx, "run", run.ID, "running", "paused", "portal_disabled", actor, ""); err != nil {
			a.logf("run %d: pause portal_disabled: %v", run.ID, err)
		}
	}
	_, _, _, held, _, _, _ := a.portal.current()
	loginPortal, _, login := a.portal.loginState()
	if held == portalID || (login && loginPortal == portalID) {
		a.ReleasePortal(ctx)
	}
	return nil
}
