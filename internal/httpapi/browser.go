package httpapi

import (
	"bytes"
	"errors"
	"net/http"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/internal/ui"
)

// Browser-Profile und Proxies (§4.10, §4.11, §9.4). Proxy-Passwörter gehen
// nur in secrets.json; keine Antwort und keine Seite gibt sie wieder aus.

type proxyJSON struct {
	ID          int64  `json:"id"`
	Name        string `json:"name"`
	Server      string `json:"server"`
	Username    string `json:"username,omitempty"`
	HasPassword bool   `json:"has_password"`
}

type proxyBody struct {
	Name          string  `json:"name"`
	Server        string  `json:"server"`
	Username      string  `json:"username"`
	Password      *string `json:"password,omitempty"`
	ClearPassword bool    `json:"clear_password,omitempty"`
}

type profileJSON struct {
	ID       int64  `json:"id"`
	Name     string `json:"name"`
	Locale   string `json:"locale"`
	Timezone string `json:"timezone"`
	ProxyID  int64  `json:"proxy_id,omitempty"`
	Humanize bool   `json:"humanize"`
}

type profileBody struct {
	Name     string `json:"name"`
	Locale   string `json:"locale"`
	Timezone string `json:"timezone"`
	ProxyID  int64  `json:"proxy_id"`
	Humanize *bool  `json:"humanize"`
}

func toProxyJSON(p app.ProxyView) proxyJSON {
	return proxyJSON{ID: p.ID, Name: p.Name, Server: p.Server, Username: p.Username, HasPassword: p.HasPassword}
}

func toProfileJSON(p store.BrowserProfile) profileJSON {
	return profileJSON{ID: p.ID, Name: p.Name, Locale: p.Locale, Timezone: p.Timezone, ProxyID: p.ProxyID, Humanize: p.Humanize}
}

func pathID(r *http.Request) int64 {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	return id
}

// writeAppError bildet die Fehler aus app/store auf HTTP ab.
func writeAppError(w http.ResponseWriter, err error) {
	var v *app.ValidationError
	switch {
	case errors.As(err, &v):
		writeJSON(w, http.StatusUnprocessableEntity, map[string]any{"error": "validation", "message": v.Error(), "fields": v.Fields})
	case errors.Is(err, store.ErrNotFound):
		writeError(w, http.StatusNotFound, "not_found", "nicht gefunden")
	case errors.Is(err, store.ErrInUse):
		writeError(w, http.StatusConflict, "in_use", err.Error())
	case errors.Is(err, app.ErrConfirmMissing):
		writeError(w, http.StatusBadRequest, "confirm_missing", "Bestätigung muss exakt "+app.ResetConfirm+" lauten")
	default:
		writeError(w, http.StatusInternalServerError, "browser", err.Error())
	}
}

// denyAgentSecret: Geheimnisse setzt nur die UI (§13, wie bei Konten).
func (a *API) denyAgentSecret(w http.ResponseWriter, r *http.Request) bool {
	if a.isAgent(r) {
		writeError(w, http.StatusForbidden, "agent_cannot_set_secret", "Zugangsdaten nur über die UI")
		return true
	}
	return false
}

func (a *API) apiProxies(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Proxies(r.Context())
	if err != nil {
		writeAppError(w, err)
		return
	}
	out := make([]proxyJSON, 0, len(list))
	for _, p := range list {
		out = append(out, toProxyJSON(p))
	}
	writeJSON(w, http.StatusOK, out)
}

func (a *API) apiProxy(w http.ResponseWriter, r *http.Request) {
	p, err := a.App.ProxyView(r.Context(), pathID(r))
	if err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, toProxyJSON(p))
}

func (a *API) apiProxyCreate(w http.ResponseWriter, r *http.Request) {
	var b proxyBody
	if !a.decode(w, r, &b) {
		return
	}
	if b.Password != nil && *b.Password != "" && a.denyAgentSecret(w, r) {
		return
	}
	pw := ""
	if b.Password != nil {
		pw = *b.Password
	}
	id, err := a.App.CreateProxy(r.Context(), store.Proxy{Name: b.Name, Server: b.Server, Username: b.Username}, pw)
	if err != nil {
		writeAppError(w, err)
		return
	}
	p, _ := a.App.ProxyView(r.Context(), id)
	writeJSON(w, http.StatusCreated, toProxyJSON(p))
}

func (a *API) apiProxyUpdate(w http.ResponseWriter, r *http.Request) {
	var b proxyBody
	if !a.decode(w, r, &b) {
		return
	}
	if ((b.Password != nil && *b.Password != "") || b.ClearPassword) && a.denyAgentSecret(w, r) {
		return
	}
	pw := ""
	if b.Password != nil {
		pw = *b.Password
	}
	id := pathID(r)
	if err := a.App.UpdateProxy(r.Context(), store.Proxy{ID: id, Name: b.Name, Server: b.Server, Username: b.Username}, pw, b.ClearPassword); err != nil {
		writeAppError(w, err)
		return
	}
	p, _ := a.App.ProxyView(r.Context(), id)
	writeJSON(w, http.StatusOK, toProxyJSON(p))
}

func (a *API) apiProxySecret(w http.ResponseWriter, r *http.Request) {
	if a.denyAgentSecret(w, r) {
		return
	}
	var b struct {
		Password string `json:"password"`
	}
	if !a.decode(w, r, &b) {
		return
	}
	if err := a.App.SetProxyPassword(r.Context(), pathID(r), b.Password); err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiProxyDelete(w http.ResponseWriter, r *http.Request) {
	if err := a.App.DeleteProxy(r.Context(), pathID(r)); err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiProfiles(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.BrowserProfiles(r.Context())
	if err != nil {
		writeAppError(w, err)
		return
	}
	out := make([]profileJSON, 0, len(list))
	for _, p := range list {
		out = append(out, toProfileJSON(p))
	}
	writeJSON(w, http.StatusOK, out)
}

func (a *API) apiProfile(w http.ResponseWriter, r *http.Request) {
	p, err := a.App.BrowserProfile(r.Context(), pathID(r))
	if err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, toProfileJSON(p))
}

func (b profileBody) profile(id int64) store.BrowserProfile {
	humanize := true
	if b.Humanize != nil {
		humanize = *b.Humanize
	}
	return store.BrowserProfile{ID: id, Name: b.Name, Locale: b.Locale, Timezone: b.Timezone, ProxyID: b.ProxyID, Humanize: humanize}
}

func (a *API) apiProfileCreate(w http.ResponseWriter, r *http.Request) {
	var b profileBody
	if !a.decode(w, r, &b) {
		return
	}
	id, err := a.App.CreateBrowserProfile(r.Context(), b.profile(0))
	if err != nil {
		writeAppError(w, err)
		return
	}
	p, _ := a.App.BrowserProfile(r.Context(), id)
	writeJSON(w, http.StatusCreated, toProfileJSON(p))
}

func (a *API) apiProfileUpdate(w http.ResponseWriter, r *http.Request) {
	var b profileBody
	if !a.decode(w, r, &b) {
		return
	}
	id := pathID(r)
	if err := a.App.UpdateBrowserProfile(r.Context(), b.profile(id)); err != nil {
		writeAppError(w, err)
		return
	}
	p, _ := a.App.BrowserProfile(r.Context(), id)
	writeJSON(w, http.StatusOK, toProfileJSON(p))
}

func (a *API) apiProfileDelete(w http.ResponseWriter, r *http.Request) {
	if err := a.App.DeleteBrowserProfile(r.Context(), pathID(r)); err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// apiBrowserReset ist `{"profile_id":n,"confirm":"PROFIL LOESCHEN"}`. Nur UI:
// das Löschen beendet Portal-Logins, das entscheidet der Mensch.
func (a *API) apiBrowserReset(w http.ResponseWriter, r *http.Request) {
	if a.isAgent(r) {
		writeError(w, http.StatusForbidden, "agent_cannot_reset", "Browserdaten löscht nur die UI")
		return
	}
	var b struct {
		ProfileID int64  `json:"profile_id"`
		Confirm   string `json:"confirm"`
	}
	if !a.decode(w, r, &b) {
		return
	}
	if err := a.App.ResetBrowserProfile(r.Context(), b.ProfileID, b.Confirm); err != nil {
		writeAppError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// UI

type profileForm struct {
	ID       int64
	Name     string
	Locale   string
	Timezone string
	ProxyID  int64
	Humanize bool
	Errors   map[string]string
}

type proxyForm struct {
	ID          int64
	Name        string
	Server      string
	Username    string
	HasPassword bool
	Errors      map[string]string
}

type profileRow struct {
	store.BrowserProfile
	ProxyName string
	Busy      bool
}

type browserData struct {
	Profiles    []profileRow
	Proxies     []app.ProxyView
	Profile     profileForm
	Proxy       proxyForm
	Zones       []string
	Confirm     string
	ResetErrors map[string]string
	ResetID     int64
}

var commonZones = []string{"Europe/Berlin", "Europe/Vienna", "Europe/Zurich", "Europe/Amsterdam", "Europe/Paris", "Europe/London", "UTC"}

func (a *API) browserData(r *http.Request) (browserData, error) {
	ctx := r.Context()
	profiles, err := a.App.BrowserProfiles(ctx)
	if err != nil {
		return browserData{}, err
	}
	proxies, err := a.App.Proxies(ctx)
	if err != nil {
		return browserData{}, err
	}
	names := map[int64]string{}
	for _, p := range proxies {
		names[p.ID] = p.Name
	}
	d := browserData{Proxies: proxies, Zones: commonZones, Confirm: app.ResetConfirm,
		Profile: profileForm{Locale: "de-DE", Timezone: "Europe/Berlin", Humanize: true}}
	holderProfile := a.App.PortalProfile()
	for _, p := range profiles {
		d.Profiles = append(d.Profiles, profileRow{BrowserProfile: p, ProxyName: names[p.ProxyID], Busy: holderProfile == p.ID})
	}
	q := r.URL.Query()
	if id, _ := strconv.ParseInt(q.Get("edit_profile"), 10, 64); id != 0 {
		if p, err := a.App.BrowserProfile(ctx, id); err == nil {
			d.Profile = profileForm{ID: p.ID, Name: p.Name, Locale: p.Locale, Timezone: p.Timezone, ProxyID: p.ProxyID, Humanize: p.Humanize}
		}
	}
	if id, _ := strconv.ParseInt(q.Get("edit_proxy"), 10, 64); id != 0 {
		if p, err := a.App.ProxyView(ctx, id); err == nil {
			d.Proxy = proxyForm{ID: p.ID, Name: p.Name, Server: p.Server, Username: p.Username, HasPassword: p.HasPassword}
		}
	}
	return d, nil
}

func (a *API) renderBrowser(w http.ResponseWriter, r *http.Request, status int, mutate func(*browserData), flash, kind string) {
	d, err := a.browserData(r)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	if mutate != nil {
		mutate(&d)
	}
	p := a.basePage(r, "Browser", "browser")
	if flash != "" {
		p.Flash, p.FlashKind = flash, kind
	}
	p.Data = d
	var buf bytes.Buffer
	if err := ui.Render(&buf, "browser", p); err != nil {
		http.Error(w, "template: "+err.Error(), http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(status)
	_, _ = w.Write(buf.Bytes())
}

func (a *API) browserPage(w http.ResponseWriter, r *http.Request) {
	a.renderBrowser(w, r, http.StatusOK, nil, "", "")
}

func validationFields(err error) (map[string]string, bool) {
	var v *app.ValidationError
	if errors.As(err, &v) {
		return v.Fields, true
	}
	return nil, false
}

func uiErrorText(err error) string {
	switch {
	case errors.Is(err, store.ErrNotFound):
		return "Nicht gefunden."
	case errors.Is(err, store.ErrInUse):
		msg := err.Error()
		if i := strings.Index(msg, ": "); i >= 0 {
			msg = msg[i+2:]
		}
		return "Noch in Benutzung: " + msg + "."
	default:
		return "Fehler: " + err.Error()
	}
}

func (a *API) uiProfileSave(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	id := pathID(r)
	proxyID, _ := strconv.ParseInt(r.FormValue("proxy_id"), 10, 64)
	p := store.BrowserProfile{ID: id, Name: r.FormValue("name"), Locale: r.FormValue("locale"),
		Timezone: r.FormValue("timezone"), ProxyID: proxyID, Humanize: r.FormValue("humanize") == "1"}
	var err error
	if id == 0 {
		_, err = a.App.CreateBrowserProfile(r.Context(), p)
	} else {
		err = a.App.UpdateBrowserProfile(r.Context(), p)
	}
	if fields, ok := validationFields(err); ok {
		a.renderBrowser(w, r, http.StatusUnprocessableEntity, func(d *browserData) {
			d.Profile = profileForm{ID: id, Name: p.Name, Locale: p.Locale, Timezone: p.Timezone, ProxyID: p.ProxyID, Humanize: p.Humanize, Errors: fields}
		}, "Profil nicht gespeichert. Bitte die markierten Felder prüfen.", "error")
		return
	}
	if err != nil {
		redirectMsg(w, r, "/browser", uiErrorText(err), "error")
		return
	}
	redirectMsg(w, r, "/browser", "Profil gespeichert.", "success")
}

func (a *API) uiProfileDelete(w http.ResponseWriter, r *http.Request) {
	if err := a.App.DeleteBrowserProfile(r.Context(), pathID(r)); err != nil {
		redirectMsg(w, r, "/browser", uiErrorText(err), "error")
		return
	}
	redirectMsg(w, r, "/browser", "Profil und Profilverzeichnis gelöscht.", "success")
}

func (a *API) uiProxySave(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	id := pathID(r)
	p := store.Proxy{ID: id, Name: r.FormValue("name"), Server: r.FormValue("server"), Username: r.FormValue("username")}
	pw := r.FormValue("password")
	var err error
	if id == 0 {
		_, err = a.App.CreateProxy(r.Context(), p, pw)
	} else {
		err = a.App.UpdateProxy(r.Context(), p, pw, r.FormValue("clear_password") == "1")
	}
	if fields, ok := validationFields(err); ok {
		a.renderBrowser(w, r, http.StatusUnprocessableEntity, func(d *browserData) {
			hasPW := false
			if id != 0 {
				if v, err := a.App.ProxyView(r.Context(), id); err == nil {
					hasPW = v.HasPassword
				}
			}
			// Das Passwort wird nicht zurück ins Formular geschrieben.
			d.Proxy = proxyForm{ID: id, Name: p.Name, Server: p.Server, Username: p.Username, HasPassword: hasPW, Errors: fields}
		}, "Proxy nicht gespeichert. Bitte die markierten Felder prüfen.", "error")
		return
	}
	if err != nil {
		redirectMsg(w, r, "/browser", uiErrorText(err), "error")
		return
	}
	redirectMsg(w, r, "/browser", "Proxy gespeichert.", "success")
}

func (a *API) uiProxyDelete(w http.ResponseWriter, r *http.Request) {
	if err := a.App.DeleteProxy(r.Context(), pathID(r)); err != nil {
		redirectMsg(w, r, "/browser", uiErrorText(err), "error")
		return
	}
	redirectMsg(w, r, "/browser", "Proxy gelöscht.", "success")
}

func (a *API) uiBrowserReset(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	id, _ := strconv.ParseInt(r.FormValue("profile_id"), 10, 64)
	err := a.App.ResetBrowserProfile(r.Context(), id, r.FormValue("confirm"))
	if errors.Is(err, app.ErrConfirmMissing) {
		a.renderBrowser(w, r, http.StatusUnprocessableEntity, func(d *browserData) {
			d.ResetID = id
			d.ResetErrors = map[string]string{"confirm": "Bitte exakt " + app.ResetConfirm + " eingeben."}
		}, "Browserdaten nicht gelöscht.", "error")
		return
	}
	if err != nil {
		redirectMsg(w, r, "/browser", uiErrorText(err), "error")
		return
	}
	redirectMsg(w, r, "/browser", "Browserdaten gelöscht. Bewerbungen, PDFs, Konten und Doppelsperre bleiben.", "success")
}
