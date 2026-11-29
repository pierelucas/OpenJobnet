package httpapi

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/run"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type runBody struct {
	PortalID         string `json:"portal_id"`
	SearchProfileID  int64  `json:"search_profile_id"`
	Mode             string `json:"mode"`
	SMTPAccountID    int64  `json:"smtp_account_id"`
	BrowserProfileID int64  `json:"browser_profile_id"`
}

func (b runBody) valid() bool {
	if b.PortalID == "" || b.SearchProfileID == 0 {
		return false
	}
	switch b.Mode {
	case "search", "generate", "full_auto":
		return true
	}
	return false
}

func (a *API) startRun(w http.ResponseWriter, r *http.Request, body runBody, actor string) {
	if body.SearchProfileID != 0 {
		portal, err := a.App.RunPortal(r.Context(), body.PortalID, body.SearchProfileID)
		if errors.Is(err, app.ErrPortalDisabled) {
			writeError(w, http.StatusConflict, "portal_disabled", err.Error())
			return
		}
		if err != nil {
			writeError(w, http.StatusBadRequest, "bad_run", err.Error())
			return
		}
		body.PortalID = portal
	}
	if !body.valid() {
		writeError(w, http.StatusBadRequest, "bad_run", "portal_id, search_profile_id und ein gültiger Modus sind Pflicht")
		return
	}
	if body.Mode == "full_auto" && actor == "agent" {
		writeError(w, http.StatusForbidden, "agent_cannot_arm_send", "Full Auto ist nur über die UI erlaubt")
		return
	}
	if body.Mode == "full_auto" && body.SMTPAccountID == 0 {
		writeError(w, http.StatusBadRequest, "smtp_missing", "Full Auto braucht ein Mailkonto")
		return
	}
	id, err := a.App.Store.CreateRun(r.Context(), body.PortalID, body.SearchProfileID, body.Mode, body.SMTPAccountID, body.BrowserProfileID)
	if err != nil {
		writeError(w, http.StatusConflict, "run", err.Error())
		return
	}
	if a.Runner != nil {
		go func() {
			// Der Handler ist hier schon fertig; Fehler stehen im Lauf und im Log.
			_ = a.Runner.Execute(context.Background(), id)
		}()
	}
	writeJSON(w, http.StatusCreated, map[string]any{"id": id})
}

func (a *API) apiRuns(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		run, ok, err := a.App.Store.ActiveRun(r.Context())
		if err != nil {
			writeError(w, http.StatusInternalServerError, "run", err.Error())
			return
		}
		if !ok {
			writeJSON(w, http.StatusOK, nil)
			return
		}
		writeJSON(w, http.StatusOK, run)
		return
	}
	var body runBody
	if !a.decode(w, r, &body) {
		return
	}
	a.startRun(w, r, body, a.actorOf(r))
}

func (a *API) apiRunAction(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.runAction(r.Context(), id, r.PathValue("action"), a.actorOf(r)); err != nil {
		code := http.StatusConflict
		if errors.Is(err, errUnknownAction) {
			code = http.StatusNotFound
		}
		writeError(w, code, "run", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

var errUnknownAction = errors.New("unbekannte Aktion")

// runAction ist Pause, Fortsetzen oder Stopp für API und UI. Stopp gibt den
// Browser frei und beendet einen offenen Handover.
func (a *API) runAction(ctx context.Context, id int64, action, actor string) error {
	from, to := "", ""
	switch action {
	case "pause":
		from, to = "running", "paused"
	case "resume":
		from, to = "paused", "running"
	case "stop":
		from, to = "", "stopped"
	default:
		return errUnknownAction
	}
	if to == "running" {
		if err := a.App.RequireRunPortalEnabled(ctx, id); err != nil {
			return err
		}
	}
	if err := a.App.Transition(ctx, "run", id, from, to, action, actor, ""); err != nil {
		return err
	}
	if to == "stopped" {
		a.App.ReleasePortalForRun(ctx, id)
	}
	if to == "running" && a.Runner != nil {
		go func() { _ = a.Runner.Execute(context.Background(), id) }()
	}
	return nil
}

// UI

type dashboardData struct {
	HasRun   bool
	Run      store.Run
	Profiles []store.SearchProfile
	Accounts []store.Account
	Browsers []store.BrowserProfile
	Portals  []map[string]any
	Off      map[string]bool // ausgeschaltete Portale (§4.1)
}

func (a *API) dashboard(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Lauf", "run")
	profiles, err := a.App.Store.SearchProfiles(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	accounts, err := a.App.Accounts(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	active, ok, err := a.App.Store.ActiveRun(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	browsers, err := a.App.BrowserProfiles(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	portals, _ := a.App.PortalList(r.Context())
	data := dashboardData{Profiles: profiles, Accounts: accounts, Browsers: browsers, Portals: portals, Off: map[string]bool{}}
	for _, p := range portals {
		if on, _ := p["enabled"].(bool); !on {
			id, _ := p["id"].(string)
			data.Off[id] = true
		}
	}
	if ok {
		data.HasRun = true
		data.Run = active
	}
	p.Data = data
	_ = uiRender(w, "dashboard", p)
}

func (a *API) uiRunStart(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	profileID, _ := strconv.ParseInt(r.FormValue("search_profile_id"), 10, 64)
	accountID, _ := strconv.ParseInt(r.FormValue("smtp_account_id"), 10, 64)
	browserID, _ := strconv.ParseInt(r.FormValue("browser_profile_id"), 10, 64)
	body := runBody{
		PortalID:         r.FormValue("portal_id"),
		SearchProfileID:  profileID,
		Mode:             r.FormValue("mode"),
		SMTPAccountID:    accountID,
		BrowserProfileID: browserID,
	}
	if profileID != 0 {
		portal, err := a.App.RunPortal(r.Context(), body.PortalID, profileID)
		if errors.Is(err, app.ErrPortalDisabled) {
			redirectMsg(w, r, "/", "Lauf nicht gestartet: "+err.Error(), "error")
			return
		}
		if err != nil {
			redirectMsg(w, r, "/", "Suchprofil passt nicht: "+err.Error(), "error")
			return
		}
		body.PortalID = portal
	}
	if !body.valid() {
		redirectMsg(w, r, "/", "Bitte Profil und Modus wählen.", "error")
		return
	}
	if body.Mode == "full_auto" && accountID == 0 {
		redirectMsg(w, r, "/", "Full Auto braucht ein Mailkonto.", "error")
		return
	}
	id, err := a.App.Store.CreateRun(r.Context(), body.PortalID, body.SearchProfileID, body.Mode, accountID, browserID)
	if err != nil {
		redirectMsg(w, r, "/", err.Error(), "error")
		return
	}
	if a.Runner != nil {
		go func() { _ = a.Runner.Execute(context.Background(), id) }()
	}
	redirectMsg(w, r, "/", "Lauf gestartet.", "success")
}

func (a *API) uiRunAction(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	action := r.PathValue("action")
	if err := a.runAction(r.Context(), id, action, "user"); err != nil {
		redirectMsg(w, r, "/", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/", "Lauf "+action+".", "success")
}

// uiJobs zeigt die Treffer.
type jobsData struct {
	Jobs   []store.JobRow
	Filter string
	Query  string
}

func (a *API) jobsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Stellen", "jobs")
	filter := r.URL.Query().Get("status")
	query := r.URL.Query().Get("q")
	list, err := a.App.Store.Jobs(r.Context(), filter, query)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = jobsData{Jobs: list, Filter: filter, Query: query}
	_ = uiRender(w, "jobs", p)
}

var _ = run.Runner{}

func (a *API) apiSearchProfiles(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		list, err := a.App.SearchProfiles(r.Context())
		if err != nil {
			writeError(w, http.StatusInternalServerError, "profiles", err.Error())
			return
		}
		type profileOut struct {
			ID       int64           `json:"id"`
			PortalID string          `json:"portal_id"`
			Name     string          `json:"name"`
			Query    json.RawMessage `json:"query"`
		}
		out := make([]profileOut, 0, len(list))
		for _, p := range list {
			q := json.RawMessage(p.QueryJSON)
			if !json.Valid(q) {
				q = json.RawMessage("{}")
			}
			out = append(out, profileOut{p.ID, p.PortalID, p.Name, q})
		}
		writeJSON(w, http.StatusOK, out)
		return
	}
	var in struct {
		PortalID  string          `json:"portal_id"`
		Name      string          `json:"name"`
		QueryJSON json.RawMessage `json:"query"`
	}
	if !a.decode(w, r, &in) {
		return
	}
	id, err := a.App.CreateSearchProfile(r.Context(), in.PortalID, in.Name, string(in.QueryJSON))
	if err != nil {
		writeError(w, http.StatusBadRequest, "bad_profile", err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"id": id})
}

func (a *API) uiSearchProfileCreate(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	km, _ := strconv.Atoi(r.FormValue("umkreis_km"))
	q, _ := json.Marshal(map[string]any{
		"was": strings.TrimSpace(r.FormValue("was")), "wo": strings.TrimSpace(r.FormValue("wo")),
		"umkreis_km": km, "size": 25, "max_pages": 3,
	})
	if _, err := a.App.CreateSearchProfile(r.Context(), r.FormValue("portal_id"), r.FormValue("name"), string(q)); err != nil {
		redirectMsg(w, r, "/", "Suchprofil nicht angelegt: "+err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/", "Suchprofil angelegt.", "success")
}
