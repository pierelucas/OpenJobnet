package httpapi

import (
	"net/http"
	"strconv"

	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type accountBody struct {
	Label              string `json:"label"`
	Host               string `json:"host"`
	Port               int    `json:"port"`
	Username           string `json:"username"`
	FromAddress        string `json:"from_address"`
	MailboxType        string `json:"mailbox_type"`
	DailyCap           int    `json:"daily_cap"`
	MinIntervalSeconds int    `json:"min_interval_seconds"`
	IMAPHost           string `json:"imap_host"`
	IMAPPort           int    `json:"imap_port"`
	IMAPUsername       string `json:"imap_username"`
	Password           string `json:"password"`
	IMAPPassword       string `json:"imap_password"`
}

func (b accountBody) account() store.Account {
	return store.Account{
		Label:              b.Label,
		Host:               b.Host,
		Port:               b.Port,
		Username:           b.Username,
		FromAddress:        b.FromAddress,
		MailboxType:        b.MailboxType,
		DailyCap:           b.DailyCap,
		MinIntervalSeconds: b.MinIntervalSeconds,
		IMAPHost:           b.IMAPHost,
		IMAPPort:           b.IMAPPort,
		IMAPUsername:       b.IMAPUsername,
	}
}

func (a *API) apiAccounts(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Accounts(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "accounts", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"accounts": list, "caps": mail.Caps})
}

func (a *API) apiAccountCreate(w http.ResponseWriter, r *http.Request) {
	var body accountBody
	if !a.decode(w, r, &body) {
		return
	}
	id, err := a.App.CreateAccount(r.Context(), body.account(), body.Password, body.IMAPPassword)
	if err != nil {
		writeError(w, http.StatusBadRequest, "account", err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"id": id})
}

func (a *API) apiAccountUpdate(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	var body accountBody
	if !a.decode(w, r, &body) {
		return
	}
	in := body.account()
	in.ID = id
	if err := a.App.UpdateAccount(r.Context(), in, body.Password, body.IMAPPassword); err != nil {
		writeError(w, http.StatusBadRequest, "account", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiAccountDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteAccount(r.Context(), id); err != nil {
		writeError(w, http.StatusConflict, "account", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiAccountSecret(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	var body struct {
		Password     string `json:"password"`
		IMAPPassword string `json:"imap_password"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if err := a.App.SetAccountSecret(r.Context(), id, body.Password, body.IMAPPassword); err != nil {
		writeError(w, http.StatusBadRequest, "account", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiAccountTest(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.TestAccount(r.Context(), id); err != nil {
		writeError(w, http.StatusBadGateway, "smtp", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiQueueSend(w http.ResponseWriter, r *http.Request) {
	var body struct {
		AccountID int64 `json:"account_id"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if a.Queue == nil {
		writeError(w, http.StatusServiceUnavailable, "queue", "Queue läuft nicht")
		return
	}
	// Der Agent sendet nur mit der Freigabe aus der UI (§12, wie worker_start).
	if a.isAgent(r) {
		if ok, err := a.App.AgentMaySend(r.Context()); err != nil || !ok {
			writeError(w, http.StatusForbidden, "agent_send_disabled", "Versand durch den Agenten ist nicht freigegeben")
			return
		}
	}
	sent, err := a.Queue.SendOnce(r.Context(), body.AccountID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "send", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"sent": sent})
}
