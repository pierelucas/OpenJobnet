package httpapi

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strconv"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func (a *API) apiMux() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/health", a.health)

	mux.HandleFunc("GET /api/settings", a.apiSettings)
	mux.HandleFunc("PUT /api/settings/dedup", a.apiSettingsDedup)
	mux.HandleFunc("PUT /api/settings/sender", a.apiSettingsSender)
	mux.HandleFunc("PUT /api/settings/llm", a.apiSettingsLLM)
	mux.HandleFunc("PUT /api/settings/llm-key", a.uiOnly(a.apiSettingsLLMKey))
	mux.HandleFunc("POST /api/settings/token/rotate", a.uiOnly(a.apiRotate))
	mux.HandleFunc("PUT /api/settings/agent-send", a.uiOnly(a.apiAgentSend))

	mux.HandleFunc("GET /api/portals", a.apiPortals)
	mux.HandleFunc("GET /api/portals/sessions", a.apiLoginStatus)
	mux.HandleFunc("PUT /api/portals/{id}", a.uiOnly(a.apiPortalEnabled))
	mux.HandleFunc("GET /api/eures", a.apiEURES)
	mux.HandleFunc("PUT /api/eures", a.uiOnly(a.apiEURESSet))
	mux.HandleFunc("POST /api/portals/{id}/login", a.uiOnly(a.apiLoginStart))
	mux.HandleFunc("POST /api/portals/{id}/sessions/{profile}/check", a.uiOnly(a.apiLoginCheck))
	mux.HandleFunc("GET /api/jobs", a.apiJobs)
	mux.HandleFunc("GET /api/jobs/{id}", a.apiJob)
	mux.HandleFunc("POST /api/jobs/enrich", a.apiJobsEnrich)
	mux.HandleFunc("GET /api/search-profiles", a.apiSearchProfiles)
	mux.HandleFunc("POST /api/search-profiles", a.apiSearchProfiles)
	mux.HandleFunc("GET /api/runs", a.apiRuns)
	mux.HandleFunc("POST /api/runs", a.apiRuns)
	mux.HandleFunc("POST /api/runs/{id}/{action}", a.apiRunAction)
	mux.HandleFunc("GET /api/applications", a.apiApplications)
	mux.HandleFunc("POST /api/applications/{id}/resend", a.apiResend)
	mux.HandleFunc("POST /api/applications/export", a.apiExport)
	mux.HandleFunc("GET /api/handover", a.apiHandoverActive)
	mux.HandleFunc("POST /api/handover/{job_id}/continue", a.apiHandoverContinue)
	mux.HandleFunc("GET /api/metrics", a.apiMetrics)
	mux.HandleFunc("GET /api/storage", a.apiStorage)

	mux.HandleFunc("GET /api/cv", a.apiCVs)
	mux.HandleFunc("POST /api/cv", a.apiCVUpload)
	mux.HandleFunc("PUT /api/cv/{id}", a.apiCVStructured)
	mux.HandleFunc("POST /api/cv/{id}/use-original", a.apiCVOriginal)

	mux.HandleFunc("GET /api/accounts", a.apiAccounts)
	mux.HandleFunc("POST /api/accounts", a.uiOnly(a.apiAccountCreate))
	mux.HandleFunc("PUT /api/accounts/{id}", a.uiOnly(a.apiAccountUpdate))
	mux.HandleFunc("DELETE /api/accounts/{id}", a.uiOnly(a.apiAccountDelete))
	mux.HandleFunc("PUT /api/accounts/{id}/secret", a.uiOnly(a.apiAccountSecret))
	mux.HandleFunc("POST /api/accounts/{id}/test", a.apiAccountTest)
	mux.HandleFunc("POST /api/accounts/{id}/test-imap", a.apiAccountTestIMAP)
	mux.HandleFunc("POST /api/queue/send", a.apiQueueSend)

	mux.HandleFunc("GET /api/proxies", a.apiProxies)
	mux.HandleFunc("POST /api/proxies", a.apiProxyCreate)
	mux.HandleFunc("GET /api/proxies/{id}", a.apiProxy)
	mux.HandleFunc("PUT /api/proxies/{id}", a.apiProxyUpdate)
	mux.HandleFunc("DELETE /api/proxies/{id}", a.apiProxyDelete)
	mux.HandleFunc("PUT /api/proxies/{id}/secret", a.apiProxySecret)
	mux.HandleFunc("GET /api/profiles", a.apiProfiles)
	mux.HandleFunc("POST /api/profiles", a.apiProfileCreate)
	mux.HandleFunc("GET /api/profiles/{id}", a.apiProfile)
	mux.HandleFunc("PUT /api/profiles/{id}", a.apiProfileUpdate)
	mux.HandleFunc("DELETE /api/profiles/{id}", a.apiProfileDelete)
	mux.HandleFunc("POST /api/browser/reset", a.apiBrowserReset)

	mux.HandleFunc("GET /api/samples", a.apiSamples)
	mux.HandleFunc("POST /api/samples", a.apiSamplesCreate)
	mux.HandleFunc("DELETE /api/samples/{id}", a.apiSamplesDelete)

	mux.HandleFunc("GET /api/rules", a.apiRules)
	mux.HandleFunc("POST /api/rules", a.apiRulesCreate)
	mux.HandleFunc("DELETE /api/rules/{id}", a.apiRulesDelete)
	return mux
}

func (a *API) decode(w http.ResponseWriter, r *http.Request, v any) bool {
	if err := json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(v); err != nil {
		writeError(w, http.StatusBadRequest, "bad_json", err.Error())
		return false
	}
	return true
}

func (a *API) apiSettings(w http.ResponseWriter, r *http.Request) {
	settings, err := a.App.Settings(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "settings", err.Error())
		return
	}
	agent, _ := a.App.AgentMaySend(r.Context())
	writeJSON(w, http.StatusOK, map[string]any{
		"settings":       settings,
		"agent_may_send": agent,
		"token_path":     a.App.TokenPath,
		"ui_token_path":  a.App.UITokenPath,
	})
}

func (a *API) apiSettingsDedup(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Days int `json:"days"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if body.Days < 1 || body.Days > 3650 {
		writeError(w, http.StatusBadRequest, "bad_range", "days muss zwischen 1 und 3650 liegen")
		return
	}
	if err := a.App.Store.SetSetting(r.Context(), "dedup_days", strconv.Itoa(body.Days)); err != nil {
		writeError(w, http.StatusInternalServerError, "settings", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"days": body.Days})
}

func (a *API) apiSettingsSender(w http.ResponseWriter, r *http.Request) {
	var body store.SenderIdentity
	if !a.decode(w, r, &body) {
		return
	}
	if !body.Complete() {
		writeError(w, http.StatusBadRequest, "sender_incomplete", "Name, Straße, PLZ, Ort, Ort der Datumszeile und E-Mail sind Pflicht")
		return
	}
	if err := a.App.SaveSender(r.Context(), body); err != nil {
		writeError(w, http.StatusInternalServerError, "settings", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiSettingsLLM(w http.ResponseWriter, r *http.Request) {
	var body struct {
		BaseURL string `json:"base_url"`
		Model   string `json:"model"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	_ = a.App.Store.SetSetting(r.Context(), "llm_base_url", strings.TrimSpace(body.BaseURL))
	_ = a.App.Store.SetSetting(r.Context(), "llm_model", strings.TrimSpace(body.Model))
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiSettingsLLMKey(w http.ResponseWriter, r *http.Request) {
	var body struct {
		APIKey string `json:"api_key"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if strings.TrimSpace(body.APIKey) == "" {
		writeError(w, http.StatusBadRequest, "empty", "api_key fehlt")
		return
	}
	sec, err := secret.Load(a.App.SecretsPath)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "secrets", err.Error())
		return
	}
	sec.LLM.APIKey = strings.TrimSpace(body.APIKey)
	if err := secret.Save(a.App.SecretsPath, sec); err != nil {
		writeError(w, http.StatusInternalServerError, "secrets", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiRotate(w http.ResponseWriter, r *http.Request) {
	token, err := secret.RotateToken(a.App.TokenPath)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "rotate", err.Error())
		return
	}
	a.setToken(token)
	writeJSON(w, http.StatusOK, map[string]any{"rotated": true})
}

func (a *API) apiAgentSend(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled bool `json:"enabled"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if err := a.App.SetAgentMaySend(r.Context(), body.Enabled); err != nil {
		writeError(w, http.StatusInternalServerError, "settings", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"enabled": body.Enabled})
}

func (a *API) apiPortals(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.PortalList(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "portals", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"portals": list})
}

func (a *API) apiJobs(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Store.Jobs(r.Context(), r.URL.Query().Get("status"), r.URL.Query().Get("q"))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "jobs", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"jobs": list})
}

func (a *API) apiJob(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	job, err := a.App.Store.Job(r.Context(), id)
	if err != nil {
		writeError(w, http.StatusNotFound, "not_found", "Stelle nicht gefunden")
		return
	}
	contacts, _ := a.App.Store.Contacts(r.Context(), id)
	writeJSON(w, http.StatusOK, map[string]any{"job": job, "contacts": contacts})
}

func (a *API) apiCVs(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.CVs(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "cv", err.Error())
		return
	}
	active, _, _ := a.App.ActiveCV(r.Context())
	writeJSON(w, http.StatusOK, map[string]any{"cv": list, "active_id": active})
}

func (a *API) apiCVUpload(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseMultipartForm(11 << 20); err != nil {
		writeError(w, http.StatusBadRequest, "bad_form", err.Error())
		return
	}
	file, header, err := r.FormFile("file")
	if err != nil {
		writeError(w, http.StatusBadRequest, "no_file", "file fehlt")
		return
	}
	defer file.Close()
	data, err := io.ReadAll(io.LimitReader(file, 10<<20+1))
	if err != nil {
		writeError(w, http.StatusBadRequest, "read", err.Error())
		return
	}
	name := strings.TrimSpace(r.FormValue("name"))
	if name == "" {
		name = strings.TrimSuffix(header.Filename, ".pdf")
	}
	cv, err := a.App.UploadCV(r.Context(), name, data)
	if err != nil {
		switch {
		case errors.Is(err, app.ErrTooLarge):
			writeError(w, http.StatusRequestEntityTooLarge, "too_large", "maximal 10 MB")
		case errors.Is(err, app.ErrNotPDF):
			writeError(w, http.StatusUnsupportedMediaType, "not_pdf", "nur PDF")
		default:
			writeError(w, http.StatusInternalServerError, "cv", err.Error())
		}
		return
	}
	_ = a.App.SetActiveCV(r.Context(), cv.ID)
	writeJSON(w, http.StatusCreated, cv)
}

func (a *API) apiCVStructured(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	var body struct {
		Structured string `json:"structured"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if err := a.App.SetCVStructured(r.Context(), id, body.Structured); err != nil {
		writeError(w, http.StatusBadRequest, "cv", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiCVOriginal(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.UseOriginalCV(r.Context(), id); err != nil {
		writeError(w, http.StatusNotFound, "cv", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiSamples(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Samples(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "samples", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"samples": list})
}

func (a *API) apiSamplesCreate(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Name string `json:"name"`
		Body string `json:"body"`
	}
	if !a.decode(w, r, &body) {
		return
	}
	if err := a.App.CreateSample(r.Context(), body.Name, body.Body); err != nil {
		writeError(w, http.StatusBadRequest, "samples", err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"ok": true})
}

func (a *API) apiSamplesDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteSample(r.Context(), id); err != nil {
		writeError(w, http.StatusInternalServerError, "samples", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (a *API) apiRules(w http.ResponseWriter, r *http.Request) {
	list, err := a.App.Rules(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "rules", err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"rules": list})
}

func (a *API) apiRulesCreate(w http.ResponseWriter, r *http.Request) {
	var body store.Rule
	if !a.decode(w, r, &body) {
		return
	}
	if err := a.App.CreateRule(r.Context(), body); err != nil {
		writeError(w, http.StatusBadRequest, "rules", err.Error())
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"ok": true})
}

func (a *API) apiRulesDelete(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err := a.App.DeleteRule(r.Context(), id); err != nil {
		writeError(w, http.StatusConflict, "rules", "Die Standardregel bleibt.")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}
