package httpapi

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/internal/ui"
)

func (a *API) uiMux() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /{$}", a.dashboard)
	mux.HandleFunc("GET /jobs", a.jobsPage)
	mux.HandleFunc("GET /applications", a.applicationsPage)
	mux.HandleFunc("GET /portals", a.portalsPage)
	mux.HandleFunc("GET /documents/cv", a.cvPage)
	mux.HandleFunc("POST /documents/cv/upload", a.cvUpload)
	mux.HandleFunc("POST /documents/cv/{id}/activate", a.cvActivate)
	mux.HandleFunc("POST /documents/cv/{id}/structured", a.cvStructured)
	mux.HandleFunc("POST /documents/cv/{id}/original", a.cvOriginal)
	mux.HandleFunc("GET /documents/cv/{id}/preview.pdf", a.cvPreview)
	mux.HandleFunc("GET /documents/letters", a.lettersPage)
	mux.HandleFunc("POST /documents/letters/active", a.lettersActive)
	mux.HandleFunc("GET /documents/letters/preview.pdf", a.lettersPreview)
	mux.HandleFunc("GET /documents/samples", a.samplesPage)
	mux.HandleFunc("POST /documents/samples", a.samplesCreate)
	mux.HandleFunc("POST /documents/samples/{id}/delete", a.samplesDelete)
	mux.HandleFunc("GET /documents/rules", a.rulesPage)
	mux.HandleFunc("POST /documents/rules", a.rulesCreate)
	mux.HandleFunc("POST /documents/rules/{id}/delete", a.rulesDelete)
	mux.HandleFunc("GET /browser", a.browserPage)
	mux.HandleFunc("POST /browser/reset", a.browserReset)
	mux.HandleFunc("GET /accounts", a.accountsPage)
	mux.HandleFunc("POST /accounts", a.accountsCreate)
	mux.HandleFunc("POST /accounts/{id}/delete", a.accountsDelete)
	mux.HandleFunc("POST /accounts/{id}/test", a.accountsTest)
	mux.HandleFunc("POST /accounts/{id}/send", a.accountsSend)
	mux.HandleFunc("GET /system", a.systemPage)
	mux.HandleFunc("GET /settings", a.settingsPage)
	mux.HandleFunc("POST /settings/sender", a.settingsSender)
	mux.HandleFunc("POST /settings/llm", a.settingsLLM)
	mux.HandleFunc("POST /settings/llm-key", a.settingsLLMKey)
	mux.HandleFunc("POST /settings/token/rotate", a.settingsRotate)
	mux.HandleFunc("POST /settings/agent-send", a.settingsAgentSend)
	return mux
}

func (a *API) basePage(r *http.Request, title, active string) ui.Page {
	p := ui.Page{Title: title, Active: active, Headless: a.Headless}
	if msg := r.URL.Query().Get("msg"); msg != "" {
		p.Flash = msg
		p.FlashKind = r.URL.Query().Get("kind")
		if p.FlashKind == "" {
			p.FlashKind = "success"
		}
	}
	return p
}

func redirectMsg(w http.ResponseWriter, r *http.Request, target, msg, kind string) {
	q := url.Values{"msg": {msg}}
	if kind != "" {
		q.Set("kind", kind)
	}
	http.Redirect(w, r, target+"?"+q.Encode(), http.StatusSeeOther)
}

type dashboardData struct {
	Running bool
	Mode    string
}

func (a *API) dashboard(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Lauf", "run")
	p.Data = dashboardData{}
	_ = uiRender(w, "dashboard", p)
}

func (a *API) jobsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Stellen", "jobs")
	_ = uiRender(w, "jobs", p)
}

func (a *API) applicationsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Bewerbungen", "applications")
	_ = uiRender(w, "applications", p)
}

type portalsData struct {
	Portals []map[string]any
}

func (a *API) portalsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Portale", "portals")
	list, err := a.App.PortalList(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = portalsData{Portals: list}
	_ = uiRender(w, "portals", p)
}

type cvPageData struct {
	CVs        []store.CV
	ActiveID   int64
	EditID     int64
	Structured string
}

func (a *API) cvPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Lebenslauf", "documents")
	cvs, err := a.App.CVs(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	data := cvPageData{CVs: cvs}
	if id, ok, _ := a.App.ActiveCV(r.Context()); ok {
		data.ActiveID = id
	}
	if v := r.URL.Query().Get("edit"); v != "" {
		if id, err := strconv.ParseInt(v, 10, 64); err == nil {
			if cv, err := a.App.CV(r.Context(), id); err == nil {
				data.EditID = id
				data.Structured = cv.StructuredJSON
				if data.Structured == "" {
					data.Structured = `{
  "name": "",
  "contact": {"email": "", "phone": "", "city": ""},
  "profile": "",
  "experience": [],
  "education": [],
  "skills": []
}`
				}
			}
		}
	}
	p.Data = data
	_ = uiRender(w, "cv", p)
}

func (a *API) cvUpload(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseMultipartForm(11 << 20); err != nil {
		redirectMsg(w, r, "/documents/cv", "Datei konnte nicht gelesen werden.", "error")
		return
	}
	file, header, err := r.FormFile("file")
	if err != nil {
		redirectMsg(w, r, "/documents/cv", "Keine Datei ausgewählt.", "error")
		return
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, 10<<20+1))
	if err != nil {
		redirectMsg(w, r, "/documents/cv", "Datei konnte nicht gelesen werden.", "error")
		return
	}
	name := strings.TrimSpace(r.FormValue("name"))
	if name == "" {
		name = strings.TrimSuffix(header.Filename, ".pdf")
	}
	if name == "" {
		name = "Lebenslauf"
	}
	cv, err := a.App.UploadCV(r.Context(), name, data)
	if err != nil {
		redirectMsg(w, r, "/documents/cv", uploadMessage(err), "error")
		return
	}
	_ = a.App.SetActiveCV(r.Context(), cv.ID)
	redirectMsg(w, r, "/documents/cv", "Lebenslauf gespeichert und aktiviert.", "success")
}

func uploadMessage(err error) string {
	switch {
	case errors.Is(err, app.ErrTooLarge):
		return "Die Datei ist größer als 10 MB."
	case errors.Is(err, app.ErrNotPDF):
		return "Nur PDF wird angenommen."
	default:
		return "Upload fehlgeschlagen: " + err.Error()
	}
}

func (a *API) cvActivate(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.SetActiveCV(r.Context(), id); err != nil {
		redirectMsg(w, r, "/documents/cv", "Lebenslauf nicht gefunden.", "error")
		return
	}
	redirectMsg(w, r, "/documents/cv", "Aktiver Lebenslauf geändert.", "success")
}

func (a *API) cvStructured(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := r.ParseForm(); err != nil {
		redirectMsg(w, r, "/documents/cv", "Formular ungültig.", "error")
		return
	}
	if err := a.App.SetCVStructured(r.Context(), id, r.FormValue("structured")); err != nil {
		redirectMsg(w, r, fmt.Sprintf("/documents/cv?edit=%d", id), "Speichern fehlgeschlagen: "+err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/documents/cv", "Lebenslauf gedruckt.", "success")
}

func (a *API) cvOriginal(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.UseOriginalCV(r.Context(), id); err != nil {
		redirectMsg(w, r, fmt.Sprintf("/documents/cv?edit=%d", id), "Original nicht vorhanden.", "error")
		return
	}
	redirectMsg(w, r, "/documents/cv", "Original wird wieder angehängt.", "success")
}

func (a *API) cvPreview(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	path, err := a.App.RenderCVPreview(r.Context(), id)
	if err != nil {
		http.Error(w, "Vorschau nicht verfügbar: "+err.Error(), http.StatusConflict)
		return
	}
	w.Header().Set("Content-Type", "application/pdf")
	http.ServeFile(w, r, path)
}

type lettersData struct {
	Templates      []map[string]string
	ActiveTemplate string
}

func (a *API) lettersPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Anschreiben", "documents")
	templates, err := a.App.Store.Templates(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	active, _ := a.App.ActiveTemplate(r.Context())
	p.Data = lettersData{Templates: templates, ActiveTemplate: active}
	_ = uiRender(w, "letters", p)
}

func (a *API) lettersActive(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	if err := a.App.SetActiveTemplate(r.Context(), r.FormValue("template")); err != nil {
		redirectMsg(w, r, "/documents/letters", "Form nicht erkannt.", "error")
		return
	}
	redirectMsg(w, r, "/documents/letters", "Form gewählt. Die Vorschau wird beim nächsten Öffnen gedruckt.", "success")
}

func (a *API) lettersPreview(w http.ResponseWriter, r *http.Request) {
	path, err := a.App.LetterPreview(r.Context(), "")
	if err != nil {
		http.Error(w, "Vorschau nicht verfügbar: "+err.Error(), http.StatusConflict)
		return
	}
	w.Header().Set("Content-Type", "application/pdf")
	http.ServeFile(w, r, path)
}

type samplesData struct {
	Samples []store.Sample
}

func (a *API) samplesPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Musteranschreiben", "documents")
	list, err := a.App.Samples(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = samplesData{Samples: list}
	_ = uiRender(w, "samples", p)
}

func (a *API) samplesCreate(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	if err := a.App.CreateSample(r.Context(), r.FormValue("name"), r.FormValue("body")); err != nil {
		redirectMsg(w, r, "/documents/samples", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/documents/samples", "Muster gespeichert.", "success")
}

func (a *API) samplesDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteSample(r.Context(), id); err != nil {
		redirectMsg(w, r, "/documents/samples", "Löschen fehlgeschlagen.", "error")
		return
	}
	redirectMsg(w, r, "/documents/samples", "Muster gelöscht.", "success")
}

type rulesData struct {
	Rules []store.Rule
}

func (a *API) rulesPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Regeln", "documents")
	list, err := a.App.Rules(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = rulesData{Rules: list}
	_ = uiRender(w, "rules", p)
}

func (a *API) rulesCreate(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	maxChars, _ := strconv.Atoi(r.FormValue("max_chars"))
	sections := strings.Split(r.FormValue("sections"), ",")
	clean := make([]string, 0, len(sections))
	for _, s := range sections {
		if v := strings.TrimSpace(s); v != "" {
			clean = append(clean, v)
		}
	}
	jsonSections, _ := json.Marshal(clean)
	rule := store.Rule{
		Name:                 strings.TrimSpace(r.FormValue("name")),
		Language:             strings.TrimSpace(r.FormValue("language")),
		MaxChars:             maxChars,
		RequiredSectionsJSON: string(jsonSections),
	}
	if err := a.App.CreateRule(r.Context(), rule); err != nil {
		redirectMsg(w, r, "/documents/rules", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/documents/rules", "Regel angelegt.", "success")
}

func (a *API) rulesDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteRule(r.Context(), id); err != nil {
		redirectMsg(w, r, "/documents/rules", "Die Standardregel bleibt.", "error")
		return
	}
	redirectMsg(w, r, "/documents/rules", "Regel gelöscht.", "success")
}

func (a *API) browserPage(w http.ResponseWriter, r *http.Request) {
	_ = uiRender(w, "browser", a.basePage(r, "Browser", "browser"))
}

func (a *API) browserReset(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	if r.FormValue("confirm") != "PROFIL LOESCHEN" {
		redirectMsg(w, r, "/browser", "Bestätigung fehlt.", "error")
		return
	}
	redirectMsg(w, r, "/browser", "Noch kein Profil vorhanden.", "error")
}

type accountsData struct {
	Accounts []store.Account
	Caps     []mail.Cap
}

func (a *API) accountsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Konten", "accounts")
	list, err := a.App.Accounts(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	p.Data = accountsData{Accounts: list, Caps: mail.Caps}
	_ = uiRender(w, "accounts", p)
}

func (a *API) accountsCreate(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	port, _ := strconv.Atoi(r.FormValue("port"))
	cap, _ := strconv.Atoi(r.FormValue("daily_cap"))
	interval, _ := strconv.Atoi(r.FormValue("min_interval_seconds"))
	imapPort, _ := strconv.Atoi(r.FormValue("imap_port"))
	acc := store.Account{
		Label:              strings.TrimSpace(r.FormValue("label")),
		Host:               strings.TrimSpace(r.FormValue("host")),
		Port:               port,
		Username:           strings.TrimSpace(r.FormValue("username")),
		FromAddress:        strings.TrimSpace(r.FormValue("from_address")),
		MailboxType:        r.FormValue("mailbox_type"),
		DailyCap:           cap,
		MinIntervalSeconds: interval,
		IMAPHost:           strings.TrimSpace(r.FormValue("imap_host")),
		IMAPPort:           imapPort,
		IMAPUsername:       strings.TrimSpace(r.FormValue("imap_username")),
	}
	if _, err := a.App.CreateAccount(r.Context(), acc, r.FormValue("password"), r.FormValue("imap_password")); err != nil {
		redirectMsg(w, r, "/accounts", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/accounts", "Konto gespeichert.", "success")
}

func (a *API) accountsDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteAccount(r.Context(), id); err != nil {
		redirectMsg(w, r, "/accounts", err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/accounts", "Konto gelöscht.", "success")
}

func (a *API) accountsTest(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.TestAccount(r.Context(), id); err != nil {
		redirectMsg(w, r, "/accounts", "Verbindung fehlgeschlagen: "+err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/accounts", "Verbindung erfolgreich, keine Mail gesendet.", "success")
}

func (a *API) accountsSend(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if a.Queue == nil {
		redirectMsg(w, r, "/accounts", "Queue ist nicht gestartet.", "error")
		return
	}
	sent, err := a.Queue.SendOnce(r.Context(), id)
	if err != nil {
		redirectMsg(w, r, "/accounts", "Senden fehlgeschlagen: "+err.Error(), "error")
		return
	}
	if !sent {
		redirectMsg(w, r, "/accounts", "Nichts zu senden.", "success")
		return
	}
	redirectMsg(w, r, "/accounts", "Eine Bewerbung wurde bearbeitet.", "success")
}

func (a *API) systemPage(w http.ResponseWriter, r *http.Request) {
	_ = uiRender(w, "system", a.basePage(r, "System", "system"))
}

type settingsData struct {
	Sender       store.SenderIdentity
	LLMBaseURL   string
	LLMModel     string
	LLMKeySet    bool
	AgentMaySend bool
	TokenPath    string
}

func (a *API) settingsPage(w http.ResponseWriter, r *http.Request) {
	p := a.basePage(r, "Einstellungen", "settings")
	sender, err := a.App.Sender(r.Context())
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	settings, _ := a.App.Settings(r.Context())
	agent, _ := a.App.AgentMaySend(r.Context())
	data := settingsData{
		Sender:       sender,
		LLMBaseURL:   settings["llm_base_url"],
		LLMModel:     settings["llm_model"],
		AgentMaySend: agent,
		TokenPath:    a.App.TokenPath,
	}
	if sec, err := secret.Load(a.App.SecretsPath); err == nil {
		data.LLMKeySet = sec.LLM.APIKey != ""
	}
	p.Data = data
	_ = uiRender(w, "settings", p)
}

func (a *API) settingsSender(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	err := a.App.SaveSender(r.Context(), store.SenderIdentity{
		Name:   strings.TrimSpace(r.FormValue("name")),
		Street: strings.TrimSpace(r.FormValue("street")),
		Zip:    strings.TrimSpace(r.FormValue("zip")),
		City:   strings.TrimSpace(r.FormValue("city")),
		Phone:  strings.TrimSpace(r.FormValue("phone")),
		Email:  strings.TrimSpace(r.FormValue("email")),
		Place:  strings.TrimSpace(r.FormValue("place")),
	})
	if err != nil {
		redirectMsg(w, r, "/settings", "Speichern fehlgeschlagen: "+err.Error(), "error")
		return
	}
	redirectMsg(w, r, "/settings", "Absender gespeichert.", "success")
}

func (a *API) settingsLLM(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	_ = a.App.Store.SetSetting(r.Context(), "llm_base_url", strings.TrimSpace(r.FormValue("base_url")))
	_ = a.App.Store.SetSetting(r.Context(), "llm_model", strings.TrimSpace(r.FormValue("model")))
	redirectMsg(w, r, "/settings", "Sprachmodell gespeichert.", "success")
}

func (a *API) settingsLLMKey(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	key := strings.TrimSpace(r.FormValue("api_key"))
	if key == "" {
		redirectMsg(w, r, "/settings", "Kein Schlüssel eingegeben.", "error")
		return
	}
	sec, err := secret.Load(a.App.SecretsPath)
	if err != nil {
		redirectMsg(w, r, "/settings", "Geheimnisdatei nicht lesbar.", "error")
		return
	}
	sec.LLM.APIKey = key
	if err := secret.Save(a.App.SecretsPath, sec); err != nil {
		redirectMsg(w, r, "/settings", "Speichern fehlgeschlagen.", "error")
		return
	}
	redirectMsg(w, r, "/settings", "Schlüssel gespeichert.", "success")
}

func (a *API) settingsRotate(w http.ResponseWriter, r *http.Request) {
	token, err := secret.RotateToken(a.App.TokenPath)
	if err != nil {
		redirectMsg(w, r, "/settings", "Token konnte nicht gedreht werden.", "error")
		return
	}
	a.setToken(token)
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookie,
		Value:    token,
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteLaxMode,
	})
	redirectMsg(w, r, "/settings", "Token gedreht.", "success")
}

func (a *API) settingsAgentSend(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	enabled := r.FormValue("enabled") == "1"
	if err := a.App.SetAgentMaySend(r.Context(), enabled); err != nil {
		redirectMsg(w, r, "/settings", "Speichern fehlgeschlagen.", "error")
		return
	}
	redirectMsg(w, r, "/settings", "Agent-Einstellung gespeichert.", "success")
}
