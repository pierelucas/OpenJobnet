package httpapi

import (
	"context"
	"errors"
	"io/fs"
	"net/http"
	"strconv"

	"github.com/pierelucas/SpamThatJob/assets"
	"github.com/pierelucas/SpamThatJob/internal/app"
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
	out := map[string]any{"job_id": id, "reason": reason, "path": "/handover/" + strconv.FormatInt(id, 10)}
	if portal, profile, ok := a.App.LoginActive(); ok {
		out["login_portal"], out["browser_profile_id"] = portal, profile
	}
	writeJSON(w, http.StatusOK, out)
}

func (a *API) apiHandoverContinue(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("job_id"), 10, 64)
	if _, _, login := a.App.LoginActive(); login && id == 0 {
		// Login-Handover: „Weiter“ nur aus der UI, der Bearer liest nur.
		if a.isAgent(r) {
			writeError(w, http.StatusForbidden, "ui_only", "Nur über die UI erlaubt")
			return
		}
		res, err := a.App.ContinueLogin(r.Context(), "user")
		if err != nil {
			writeError(w, http.StatusBadGateway, "login", err.Error())
			return
		}
		a.resumeRuns(res.ResumeRunIDs)
		writeJSON(w, http.StatusOK, res)
		return
	}
	res, err := a.continueHandover(r.Context(), id, a.actorOf(r))
	if errors.Is(err, app.ErrNoHandover) {
		writeError(w, http.StatusNotFound, "no_handover", "kein Handover für diese Stelle")
		return
	}
	if err != nil {
		writeError(w, http.StatusBadGateway, "handover", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, res)
}

// continueHandover ruft „Weiter“ und setzt einen wartenden Lauf fort.
func (a *API) continueHandover(ctx context.Context, jobID int64, actor string) (app.ContinueResult, error) {
	res, err := a.App.ContinueHandover(ctx, jobID, actor)
	if err == nil && res.ResumeRunID != 0 && a.Runner != nil {
		runID := res.ResumeRunID
		go func() { _ = a.Runner.Execute(context.Background(), runID) }()
	}
	return res, err
}

type handoverData struct {
	JobID  int64
	Reason string
	Active bool
	// Login-Handover: Portal und Profil.
	LoginPortal  string
	LoginProfile int64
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
	if portal, profile, ok := a.App.LoginActive(); ok {
		data.LoginPortal, data.LoginProfile = portal, profile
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
	id, _ := strconv.ParseInt(r.PathValue("job_id"), 10, 64)
	if _, _, login := a.App.LoginActive(); login && id == 0 {
		a.continueLogin(w, r)
		return
	}
	res, err := a.continueHandover(r.Context(), id, "user")
	back := "/handover/" + strconv.FormatInt(id, 10)
	switch {
	case errors.Is(err, app.ErrNoHandover):
		redirectMsg(w, r, "/", "Für diese Stelle läuft kein Handover.", "error")
	case err != nil:
		redirectMsg(w, r, back, "Weiter fehlgeschlagen: "+err.Error(), "error")
	case res.State == "still_blocked":
		redirectMsg(w, r, back, "Die Seite ist noch gesperrt. Bitte in der Ansicht abschließen.", "error")
	default:
		redirectMsg(w, r, "/jobs", "Handover beendet. Stelle ist jetzt "+res.JobStatus+".", "success")
	}
}
