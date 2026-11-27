package httpapi

import (
	"net/http"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

func (a *API) apiApplications(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Applications(r.Context(), r.URL.Query().Get("status"))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "applications", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"applications": list})
}

func (a *API) apiResend(w http.ResponseWriter, r *http.Request) {
	// Neuversenden ist eine bewusste Nutzeraktion. MCP darf sie nicht auslösen.
	if strings.TrimSpace(r.Header.Get("Authorization")) != "" {
		writeError(w, http.StatusForbidden, "manual_only", "Neuversenden ist nur über die UI erlaubt")
		return
	}
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	var body struct {
		SMTPAccountID int64 `json:"smtp_account_id"`
	}
	if r.ContentLength > 0 && !a.decode(w, r, &body) {
		return
	}
	newID, err := a.App.Resend(r.Context(), id, body.SMTPAccountID)
	if err != nil {
		writeError(w, http.StatusConflict, "resend", err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"application_id": newID})
}

func (a *API) apiAccountTestIMAP(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.TestIMAP(r.Context(), id); err != nil {
		writeError(w, http.StatusBadGateway, "imap", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// uiResend ist der Weg aus der Control-UI.
func (a *API) uiResend(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	_ = r.ParseForm()
	accountID, _ := strconv.ParseInt(r.FormValue("smtp_account_id"), 10, 64)
	if _, err := a.App.Resend(r.Context(), id, accountID); err != nil {
		redirectMsg(w, r, "/applications", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/applications", "Neuer Versuch eingereiht.", "success")
}

type applicationsData struct {
	Rows   []store.ApplicationRow
	Filter string
}

func (a *API) applicationsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Bewerbungen", "applications")
	filter := r.URL.Query().Get("status")
	list, err := a.App.Applications(r.Context(), filter)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = applicationsData{Rows: list, Filter: filter}
	_ = uiRender(w, "applications", p)
}
