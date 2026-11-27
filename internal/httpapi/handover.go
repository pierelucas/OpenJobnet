package httpapi

import (
	"io/fs"
	"net/http"
	"strconv"

	"github.com/pierelucas/SpamThatJob/assets"
	"github.com/pierelucas/SpamThatJob/internal/handover"
)

func (a *API) novncFS() (http.Handler, error) {
	sub, err := fs.Sub(assets.FS, "novnc")
	if err != nil {
		return nil, err
	}
	return http.StripPrefix("/assets/novnc/", http.FileServer(http.FS(sub))), nil
}

func (a *API) apiHandoverActive(w http.ResponseWriter, r *http.Request) {
	if a.Handover == nil {
		writeJSON(w, http.StatusOK, nil)
		return
	}
	id, reason, _, ok := a.Handover.Active()
	if !ok {
		writeJSON(w, http.StatusOK, nil)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"job_id": id, "reason": reason, "path": "/handover/" + strconv.FormatInt(id, 10)})
}

func (a *API) apiHandoverContinue(w http.ResponseWriter, r *http.Request) {
	if a.Handover == nil {
		writeError(w, http.StatusNotFound, "handover", "kein Handover")
		return
	}
	a.Handover.Stop()
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

type handoverData struct {
	JobID  int64
	Reason string
	Active bool
}

func (a *API) handoverPage(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("job_id"), 10, 64)
	p := a.basePage(r, "Handover", "run")
	data := handoverData{JobID: id}
	if a.Handover != nil {
		activeID, reason, _, ok := a.Handover.Active()
		if ok && (id == 0 || activeID == id) {
			data.Active = true
			data.JobID = activeID
			data.Reason = reason
		}
	}
	p.Data = data
	_ = uiRender(w, "handover", p)
}

func (a *API) handoverWS(w http.ResponseWriter, r *http.Request) {
	if a.Handover == nil {
		http.NotFound(w, r)
		return
	}
	id, _ := strconv.ParseInt(r.PathValue("job_id"), 10, 64)
	activeID, _, target, ok := a.Handover.Active()
	if !ok || (id != 0 && activeID != id) {
		http.NotFound(w, r)
		return
	}
	handover.Proxy(w, r, target)
}

func (a *API) uiHandoverContinue(w http.ResponseWriter, r *http.Request) {
	if a.Handover != nil {
		a.Handover.Stop()
	}
	redirectMsg(w, r, "/", "Handover beendet.", "success")
}
