package httpapi

import (
	"net/http"
	"path"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/metrics"
)

func (a *API) apiMetrics(w http.ResponseWriter, r *http.Request) {
	if a.Metrics == nil {
		writeJSON(w, http.StatusOK, metrics.Snapshot{})
		return
	}
	writeJSON(w, http.StatusOK, a.Metrics.Snapshot())
}

func (a *API) apiStorage(w http.ResponseWriter, r *http.Request) {
	out, err := a.App.Storage(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "storage", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, out)
}

func (a *API) apiExport(w http.ResponseWriter, r *http.Request) {
	var body struct {
		IDs []int64 `json:"ids"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	file, err := a.App.Export(r.Context(), body.IDs)
	if err != nil {
		writeError(w, http.StatusBadRequest, "export", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"path": file, "url": "/exports/" + path.Base(file)})
}

func (a *API) exportFile(w http.ResponseWriter, r *http.Request) {
	name := path.Base(r.PathValue("name"))
	if name == "" || strings.Contains(name, "..") {
		http.NotFound(w, r)
		return
	}
	file := path.Join(a.App.DataDir, "exports", name)
	http.ServeFile(w, r, file)
}

func (a *API) uiExport(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	ids := []int64{}
	for _, v := range r.Form["ids"] {
		if id, err := strconv.ParseInt(v, 10, 64); err == nil {
			ids = append(ids, id)
		}
	}
	file, err := a.App.Export(r.Context(), ids)
	if err != nil {
		redirectMsg(w, r, "/applications", err.Error(), "error")
		return
	}
	http.Redirect(w, r, "/exports/"+path.Base(file), http.StatusSeeOther)
}
