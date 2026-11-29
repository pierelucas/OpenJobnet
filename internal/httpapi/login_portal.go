package httpapi

import (
	"context"
	"errors"
	"net/http"
	"strconv"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// Portal-Login per Handover. Starten und Prüfen nur aus der UI-Sitzung
// (uiOnly): der Bearer darf den Zustand lesen, aber keinen Browser öffnen,
// in dem sich ein Mensch anmelden soll.

func (a *API) resumeRuns(ids []int64) {
	if a.Runner == nil {
		return
	}
	for _, id := range ids {
		runID := id
		go func() { _ = a.Runner.Execute(context.Background(), runID) }()
	}
}

func loginErrorText(err error) string {
	switch {
	case errors.Is(err, app.ErrNoLogin):
		return "Dieses Portal braucht keine Anmeldung."
	case errors.Is(err, app.ErrBrowserBusy):
		return "Der Browser ist gerade belegt (Handover oder Anreicherung). Bitte später erneut."
	case errors.Is(err, app.ErrNoBrowser):
		return "Kein Browser-Worker verfügbar."
	case errors.Is(err, app.ErrHeadless):
		return "Im Headless-Betrieb gibt es keinen Handover. Bitte mit Display starten."
	case errors.Is(err, store.ErrNotFound):
		return "Browser-Profil nicht gefunden."
	}
	return "Anmeldung fehlgeschlagen: " + err.Error()
}

func (a *API) apiLoginStatus(w http.ResponseWriter, r *http.Request) {
	st, err := a.App.LoginStatus(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "login_status", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, st)
}

func (a *API) apiLoginStart(w http.ResponseWriter, r *http.Request) {
	var in struct {
		BrowserProfileID int64 `json:"browser_profile_id"`
	}
	if !a.decode(w, r, &in) {
		return
	}
	res, err := a.App.StartLogin(r.Context(), r.PathValue("id"), in.BrowserProfileID, "user")
	if err != nil {
		writeError(w, loginStatusCode(err), "login", loginErrorText(err))
		return
	}
	a.resumeRuns(res.ResumeRunIDs)
	writeJSON(w, http.StatusOK, res)
}

func (a *API) apiLoginCheck(w http.ResponseWriter, r *http.Request) {
	profile, _ := strconv.ParseInt(r.PathValue("profile"), 10, 64)
	res, err := a.App.CheckLogin(r.Context(), r.PathValue("id"), profile, "user")
	if err != nil {
		writeError(w, loginStatusCode(err), "login", loginErrorText(err))
		return
	}
	a.resumeRuns(res.ResumeRunIDs)
	writeJSON(w, http.StatusOK, res)
}

func loginStatusCode(err error) int {
	switch {
	case errors.Is(err, app.ErrNoLogin), errors.Is(err, store.ErrNotFound):
		return http.StatusNotFound
	case errors.Is(err, app.ErrBrowserBusy):
		return http.StatusConflict
	case errors.Is(err, app.ErrNoBrowser), errors.Is(err, app.ErrHeadless):
		return http.StatusServiceUnavailable
	}
	return http.StatusBadGateway
}

func (a *API) uiLoginStart(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	profile, _ := strconv.ParseInt(r.FormValue("browser_profile_id"), 10, 64)
	res, err := a.App.StartLogin(r.Context(), r.PathValue("id"), profile, "user")
	if err != nil {
		redirectMsg(w, r, "/portals", loginErrorText(err), "error")
		return
	}
	if res.State == "handover" {
		http.Redirect(w, r, res.Handover, http.StatusSeeOther)
		return
	}
	a.resumeRuns(res.ResumeRunIDs)
	redirectMsg(w, r, "/portals", "Profil ist angemeldet."+resumeText(res), "success")
}

func (a *API) uiLoginCheck(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	profile, _ := strconv.ParseInt(r.FormValue("browser_profile_id"), 10, 64)
	res, err := a.App.CheckLogin(r.Context(), r.PathValue("id"), profile, "user")
	if err != nil {
		redirectMsg(w, r, "/portals", loginErrorText(err), "error")
		return
	}
	a.resumeRuns(res.ResumeRunIDs)
	if res.State == "logged_in" {
		redirectMsg(w, r, "/portals", "Angemeldet."+resumeText(res), "success")
		return
	}
	redirectMsg(w, r, "/portals", "Nicht angemeldet. Bitte „Anmelden“ wählen.", "error")
}

func (a *API) uiLoginCancel(w http.ResponseWriter, r *http.Request) {
	a.App.CancelLogin(r.Context())
	redirectMsg(w, r, "/portals", "Anmeldung abgebrochen.", "")
}

func resumeText(res app.LoginResult) string {
	if res.ResumedJobs == 0 && len(res.ResumeRunIDs) == 0 {
		return ""
	}
	return " " + strconv.Itoa(res.ResumedJobs) + " Stellen und " + strconv.Itoa(len(res.ResumeRunIDs)) + " Läufe laufen weiter."
}

// continueLogin ist „Weiter“ im Login-Handover (/handover/0).
func (a *API) continueLogin(w http.ResponseWriter, r *http.Request) {
	res, err := a.App.ContinueLogin(r.Context(), "user")
	switch {
	case errors.Is(err, app.ErrNoLoginActive):
		redirectMsg(w, r, "/portals", "Es läuft keine Anmeldung.", "error")
	case err != nil:
		redirectMsg(w, r, "/handover/0", "Weiter fehlgeschlagen: "+err.Error(), "error")
	case res.State == "still_blocked":
		redirectMsg(w, r, "/handover/0", "Noch nicht angemeldet. Bitte in der Ansicht abschließen.", "error")
	default:
		a.resumeRuns(res.ResumeRunIDs)
		redirectMsg(w, r, "/portals", "Angemeldet."+resumeText(res), "success")
	}
}
