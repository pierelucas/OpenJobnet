package httpapi

import (
	"errors"
	"net/http"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

// apiPortalEnabled schaltet ein Portal (§4.1). Nur UI-Sitzung: ein Agent darf
// kein Portal einschalten.
func (a *API) apiPortalEnabled(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled *bool `json:"enabled"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if body.Enabled == nil {
		writeError(w, http.StatusBadRequest, "bad_portal", "enabled ist Pflicht")
		return
	}
	id := r.PathValue("id")
	if err := a.App.SetPortalEnabled(r.Context(), id, *body.Enabled, "user"); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "portal", "Portal unbekannt")
			return
		}
		writeError(w, http.StatusInternalServerError, "portal", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"id": id, "enabled": *body.Enabled})
}

func (a *API) uiPortalEnabled(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	on := r.FormValue("enabled") == "1"
	if err := a.App.SetPortalEnabled(r.Context(), r.PathValue("id"), on, "user"); err != nil {
		redirectMsg(w, r, "/portals", "Portal nicht geschaltet: "+err.Error(), "error")
		return
	}
	msg := "Portal ausgeschaltet. Es startet keine Läufe und reichert keine Stellen an; ein laufender Lauf ist pausiert."
	if on {
		msg = "Portal eingeschaltet."
	}
	redirectMsg(w, r, "/portals", msg, "success")
}

// apiEURES meldet den EURES-Kontaktweg (§6.4): an/aus, Tageszähler,
// Backoff, Sperre. Keine Stellendaten.
func (a *API) apiEURES(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, a.App.EURESState(r.Context()))
}

// apiEURESSet schaltet den Weg. Nur UI-Sitzung.
func (a *API) apiEURESSet(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled *bool `json:"enabled"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if body.Enabled == nil {
		writeError(w, http.StatusBadRequest, "bad_eures", "enabled ist Pflicht")
		return
	}
	if err := a.App.SetEURESEnabled(r.Context(), *body.Enabled); err != nil {
		writeError(w, http.StatusInternalServerError, "eures", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, a.App.EURESState(r.Context()))
}

func (a *API) uiEURES(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	on := r.FormValue("enabled") == "1"
	if err := a.App.SetEURESEnabled(r.Context(), on); err != nil {
		redirectMsg(w, r, "/portals", "EURES nicht geschaltet: "+err.Error(), "error")
		return
	}
	msg := "EURES-Kontaktweg ausgeschaltet."
	if on {
		msg = "EURES-Kontaktweg eingeschaltet."
	}
	redirectMsg(w, r, "/portals#eures", msg, "success")
}
