package app

import (
	"context"
	"errors"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/source/eures"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// EURESPath ist der EURES-Kontaktweg (§6.4, internal/source/eures).
type EURESPath interface {
	Contacts(ctx context.Context, id string) ([]source.Contact, error)
	Snapshot(ctx context.Context) eures.State
}

// SettingEURES schaltet den Weg: "0" aus, sonst an (Voreinstellung an,
// Juelz 29.11.2026).
const SettingEURES = "eures_contacts"

// EURESStatus ist der Zustand für UI, API und MCP.
type EURESStatus struct {
	Available     bool      `json:"available"`
	Enabled       bool      `json:"enabled"`
	RequestsToday int       `json:"requests_today"`
	DailyLimit    int       `json:"daily_limit"`
	BackoffUntil  time.Time `json:"backoff_until,omitempty"`
	Blocked       bool      `json:"blocked"`
	BlockReason   string    `json:"block_reason,omitempty"`
}

// EURESEnabled sagt, ob der Weg an ist.
func (a *App) EURESEnabled(ctx context.Context) bool {
	if a.EURES == nil {
		return false
	}
	v, ok, err := a.Store.Setting(ctx, SettingEURES)
	if err != nil {
		return false
	}
	return !ok || v != "0"
}

// SetEURESEnabled schaltet den Weg. Nur aus der UI-Sitzung (httpapi: uiOnly).
func (a *App) SetEURESEnabled(ctx context.Context, on bool) error {
	v := "0"
	if on {
		v = "1"
	}
	return a.Store.SetSetting(ctx, SettingEURES, v)
}

func (a *App) EURESState(ctx context.Context) EURESStatus {
	out := EURESStatus{Available: a.EURES != nil, Enabled: a.EURESEnabled(ctx)}
	if a.EURES != nil {
		st := a.EURES.Snapshot(ctx)
		out.RequestsToday, out.DailyLimit, out.BackoffUntil = st.RequestsToday, st.DailyLimit, st.BackoffUntil
		out.Blocked, out.BlockReason = st.Blocked, st.BlockReason
	}
	return out
}

// euresClass gibt nur die Fehlerklasse weiter (§17: keine Stellendaten im Log).
func euresClass(err error) string {
	for _, e := range []error{eures.ErrDailyLimit, eures.ErrBackoff, eures.ErrBlocked, eures.ErrNotFound, eures.ErrBadID, context.Canceled, context.DeadlineExceeded} {
		if errors.Is(err, e) {
			return e.Error()
		}
	}
	return "eures_error"
}

// enrichViaEURES holt Kontakte einer BA-Stelle über EURES, wenn das JSON
// keine Bewerbungsadresse hatte. Fehler halten die Anreicherung nicht auf:
// die Stelle geht weiter zum Browserweg oder nach `needs_contact`.
// Gespeichert werden nur E-Mail-Kontakte mit source=eures. Verneint der
// Bewerbungshinweis der Quelle den Mailweg, bekommen sie kein
// Bewerbungsflag; ist er widersprüchlich, werden sie verworfen.
func (a *App) enrichViaEURES(ctx context.Context, jobID int64, prov source.Provider, d source.Detail) {
	if !a.EURESEnabled(ctx) {
		return
	}
	id := d.EURESID
	if id == "" || !eures.ValidID(id) {
		var err error
		if id, err = eures.IDFromRefnr(d.BARefnr); err != nil {
			return
		}
	}
	contacts, err := a.EURES.Contacts(ctx, id)
	if err != nil {
		a.logf("enrich %d: eures: %s", jobID, euresClass(err))
		return
	}
	contacts = source.GateContacts(contacts, source.HintIntent(prov, d.RawJSON))
	if len(contacts) == 0 {
		return
	}
	if err := a.Store.SaveEnrichment(ctx, jobID, "", "", toNewContacts(contacts)); err != nil {
		a.logf("enrich %d: eures: save: %v", jobID, err)
	}
}

var _ eures.Counter = (*store.Store)(nil)
