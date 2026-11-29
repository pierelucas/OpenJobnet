package httpapi

import (
	"net/http"

	"github.com/pierelucas/SpamThatJob/internal/app"
)

// apiJobsEnrich ist `POST /api/jobs/enrich` mit `{"ids":[], "browser_profile_id":n}`.
// Dieselbe Funktion wie das MCP-Werkzeug `jobs_enrich`.
func (a *API) apiJobsEnrich(w http.ResponseWriter, r *http.Request) {
	var body struct {
		IDs              []int64 `json:"ids"`
		BrowserProfileID int64   `json:"browser_profile_id"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if len(body.IDs) == 0 || len(body.IDs) > 100 {
		writeError(w, http.StatusBadRequest, "bad_ids", "1 bis 100 IDs")
		return
	}
	res := a.App.EnrichJobs(r.Context(), body.IDs, app.EnrichOptions{
		BrowserProfileID: body.BrowserProfileID,
		Actor:            a.actorOf(r),
		SessionID:        r.Header.Get("X-Agent-Session"),
	})
	writeJSON(w, http.StatusOK, map[string]any{"results": res})
}
