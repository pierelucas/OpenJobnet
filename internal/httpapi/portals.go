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
