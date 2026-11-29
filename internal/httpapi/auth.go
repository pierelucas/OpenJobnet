package httpapi

import (
	"net/http"
	"net/url"
	"strings"
	"sync"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/handover"
	"github.com/pierelucas/SpamThatJob/internal/metrics"
	"github.com/pierelucas/SpamThatJob/internal/queue"
	"github.com/pierelucas/SpamThatJob/internal/run"
	"github.com/pierelucas/SpamThatJob/internal/secret"
)

type API struct {
	App      *app.App
	Queue    *queue.Sender
	Runner   *run.Runner
	MCP      http.Handler
	Metrics  *metrics.Sampler
	Handover *handover.Manager
	Token    string // MCP-/API-Bearer
	UIToken  string // Login der Control-UI, getrennt vom Bearer
	Version  string
	Headless bool

	mu       sync.RWMutex
	sessions *sessionStore
}

func (a *API) token() string {
	a.mu.RLock()
	defer a.mu.RUnlock()
	return a.Token
}

func (a *API) setToken(t string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.Token = t
}

func (a *API) uiToken() string {
	a.mu.RLock()
	defer a.mu.RUnlock()
	return a.UIToken
}

func (a *API) setUIToken(t string) {
	a.mu.Lock()
	a.UIToken = t
	a.mu.Unlock()
	a.sessionStore().clear()
}

func (a *API) Router() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /assets/primer.css", a.primerCSS)
	mux.HandleFunc("GET /assets/icons/{name}", a.icon)
	// Browser fragen /favicon.ico ohne Rücksicht auf <link rel="icon"> an.
	mux.HandleFunc("GET /favicon.ico", func(w http.ResponseWriter, r *http.Request) {
		http.Redirect(w, r, "/assets/icons/mail.svg", http.StatusMovedPermanently)
	})
	if novnc, err := a.novncFS(); err == nil {
		mux.Handle("GET /assets/novnc/", novnc)
	}

	mux.HandleFunc("GET /login", a.loginPage)
	mux.HandleFunc("POST /login", a.login)
	mux.HandleFunc("POST /logout", a.logout)

	if !a.Headless {
		mux.Handle("/", a.requireSession(a.sameOrigin(a.uiMux())))
	}
	mux.Handle("/api/", a.authenticate(a.sameOrigin(a.apiMux())))
	if a.MCP != nil {
		mux.Handle("/mcp", a.authenticate(a.MCP))
	} else {
		mux.Handle("/mcp", a.authenticate(http.NotFoundHandler()))
	}
	return mux
}

func (a *API) authenticate(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if a.authenticated(r) {
			next.ServeHTTP(w, r)
			return
		}
		writeError(w, http.StatusUnauthorized, "unauthorized", "Bearer-Token fehlt oder ist falsch")
	})
}

func (a *API) requireSession(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if a.uiSession(r) {
			next.ServeHTTP(w, r)
			return
		}
		// Websocket (Handover) und andere Nicht-Navigationen bekommen 401
		// statt eines Login-Redirects (BUILD §6).
		if strings.EqualFold(r.Header.Get("Upgrade"), "websocket") || r.Header.Get("Authorization") != "" {
			writeError(w, http.StatusUnauthorized, "unauthorized", "UI-Sitzung fehlt")
			return
		}
		target := r.URL.RequestURI()
		http.Redirect(w, r, "/login?next="+url.QueryEscape(target), http.StatusSeeOther)
	})
}

func (a *API) authenticated(r *http.Request) bool {
	if a.uiSession(r) {
		return true
	}
	return a.validBearer(r)
}

func (a *API) validBearer(r *http.Request) bool {
	h := r.Header.Get("Authorization")
	const prefix = "Bearer "
	if len(h) <= len(prefix) || h[:len(prefix)] != prefix {
		return false
	}
	return secret.Equal(h[len(prefix):], a.token())
}

func (a *API) login(w http.ResponseWriter, r *http.Request) {
	if err := r.ParseForm(); err != nil {
		http.Error(w, "bad form", http.StatusBadRequest)
		return
	}
	given := strings.TrimSpace(r.FormValue("token"))
	ui := a.uiToken()
	if ui == "" || !secret.Equal(given, ui) {
		msg := "Token ist falsch."
		if given != "" && secret.Equal(given, a.token()) {
			// Häufig nach dem Update: früher galt der MCP-Token auch für die UI.
			msg = "Das ist der MCP-Token. Die UI nutzt jetzt einen eigenen Token, siehe unten."
		}
		a.renderLogin(w, http.StatusUnauthorized, msg)
		return
	}
	id, err := a.sessionStore().create()
	if err != nil {
		http.Error(w, "session", http.StatusInternalServerError)
		return
	}
	setSessionCookie(w, r, id, int(sessionTTL.Seconds()))
	http.Redirect(w, r, localTarget(r.FormValue("next")), http.StatusSeeOther)
}

func (a *API) logout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(uiCookie); err == nil {
		a.sessionStore().remove(c.Value)
	}
	setSessionCookie(w, r, "", -1)
	http.Redirect(w, r, "/login", http.StatusSeeOther)
}

func (a *API) loginPage(w http.ResponseWriter, r *http.Request) {
	a.renderLogin(w, http.StatusOK, "")
}

func (a *API) renderLogin(w http.ResponseWriter, status int, message string) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(status)
	_ = uiRenderLogin(w, uiPage{
		Title: "Anmelden",
		Flash: message,
		Data:  a.App.UITokenPath,
	})
}

// isAgent: alles außer einer gültigen UI-Sitzung ohne Authorization-Header.
// Der Bearer allein ist nie „user“, auch nicht als Cookie.
func (a *API) isAgent(r *http.Request) bool {
	return strings.TrimSpace(r.Header.Get("Authorization")) != "" || !a.uiSession(r)
}

func (a *API) actorOf(r *http.Request) string {
	if a.isAgent(r) {
		return "agent"
	}
	return "user"
}

// localTarget lässt nur einen Pfad auf diesem Host zu. "//host" und "/\host"
// würden Browser sonst auf einen fremden Host leiten.
func localTarget(next string) string {
	if next == "" || next[0] != '/' || strings.HasPrefix(next, "//") || strings.HasPrefix(next, "/\\") ||
		strings.ContainsAny(next, "\r\n") {
		return "/"
	}
	u, err := url.Parse(next)
	if err != nil || u.Scheme != "" || u.Host != "" {
		return "/"
	}
	return next
}

// sameOrigin weist schreibende Cookie-Anfragen ab, deren Origin nicht zum
// Host passt. Das SameSite=Lax-Cookie schützt nicht gegen Seiten auf einem
// anderen localhost-Port, die zählen als gleiche Site. Bearer-Aufrufe kommen
// nicht aus dem Browser und tragen kein Cookie-Risiko.
func (a *API) sameOrigin(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case http.MethodGet, http.MethodHead, http.MethodOptions:
			next.ServeHTTP(w, r)
			return
		}
		if a.isAgent(r) {
			next.ServeHTTP(w, r)
			return
		}
		if origin := r.Header.Get("Origin"); origin != "" {
			u, err := url.Parse(origin)
			if err != nil || u.Host != r.Host {
				writeError(w, http.StatusForbidden, "cross_origin", "Anfrage von fremder Herkunft")
				return
			}
		} else if site := r.Header.Get("Sec-Fetch-Site"); site != "" && site != "same-origin" && site != "none" {
			writeError(w, http.StatusForbidden, "cross_origin", "Anfrage von fremder Herkunft")
			return
		}
		next.ServeHTTP(w, r)
	})
}

// uiOnly sperrt eine Route für den Bearer. Das betrifft alles, was der Mensch
// entscheidet: Zugangsdaten, Limits, Token und die Versandfreigabe.
func (a *API) uiOnly(h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if a.isAgent(r) {
			writeError(w, http.StatusForbidden, "ui_only", "Nur über die UI erlaubt")
			return
		}
		h(w, r)
	}
}
