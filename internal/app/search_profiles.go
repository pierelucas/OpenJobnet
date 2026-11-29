package app

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

// ErrProfilePortal heißt: Suchprofil und Portal des Laufs passen nicht.
var ErrProfilePortal = errors.New("profile_portal_mismatch")

// RunPortal liefert das Portal eines Laufs aus dem Suchprofil. Ein
// angegebenes Portal muss dazu passen; das query_json ist portalspezifisch.
func (a *App) RunPortal(ctx context.Context, portalID string, profileID int64) (string, error) {
	p, err := a.Store.SearchProfile(ctx, profileID)
	if err != nil {
		return "", err
	}
	if portalID != "" && portalID != p.PortalID {
		return "", fmt.Errorf("%w: Profil gehört zu %q", ErrProfilePortal, p.PortalID)
	}
	if !a.Sources.Has(p.PortalID) {
		return "", fmt.Errorf("portal %q ist nicht registriert", p.PortalID)
	}
	if err := a.RequirePortalEnabled(ctx, p.PortalID); err != nil {
		return "", err
	}
	return p.PortalID, nil
}

// CreateSearchProfile prüft das query_json mit dem Provider.
func (a *App) CreateSearchProfile(ctx context.Context, portalID, name, queryJSON string) (int64, error) {
	name = strings.TrimSpace(name)
	if name == "" || len(name) > 80 {
		return 0, errors.New("name: 1 bis 80 Zeichen")
	}
	prov, err := a.provider(portalID)
	if err != nil {
		return 0, err
	}
	if !json.Valid([]byte(queryJSON)) {
		return 0, errors.New("query_json ist kein JSON")
	}
	if _, err := prov.ParseQuery(queryJSON); err != nil {
		return 0, fmt.Errorf("query_json: %w", err)
	}
	return a.Store.CreateSearchProfile(ctx, portalID, name, queryJSON)
}

func (a *App) SearchProfiles(ctx context.Context) ([]store.SearchProfile, error) {
	return a.Store.SearchProfiles(ctx)
}
