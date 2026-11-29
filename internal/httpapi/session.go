package httpapi

import (
	"crypto/rand"
	"encoding/hex"
	"net/http"
	"sync"
	"time"
)

// Die Control-UI meldet sich mit einem eigenen UI-Token an ({data}/ui.token),
// nicht mit dem MCP-Bearer. Nach dem Login trägt das Cookie nur eine
// zufällige Sitzungs-ID, die der Daemon im Speicher hält. Wer nur den Bearer
// kennt, kommt so an keine „nur UI“-Route; ein Bearer im Cookie ist keine
// gültige Sitzung.

// uiCookie heißt anders als das alte stj_session, damit alte Cookies mit dem
// Bearer-Wert nach dem Update einfach ignoriert werden.
const uiCookie = "stj_ui"

const (
	sessionTTL      = 12 * time.Hour
	maxSessions     = 64
	sessionIDLength = 32
)

type sessionStore struct {
	mu       sync.Mutex
	sessions map[string]time.Time // ID → Ablauf
	now      func() time.Time
}

func newSessionStore() *sessionStore {
	return &sessionStore{sessions: map[string]time.Time{}, now: time.Now}
}

// create legt eine Sitzung an. Abgelaufene werden dabei entfernt; über
// maxSessions fällt die älteste heraus.
func (s *sessionStore) create() (string, error) {
	buf := make([]byte, sessionIDLength)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	id := hex.EncodeToString(buf)
	s.mu.Lock()
	defer s.mu.Unlock()
	now := s.now()
	var oldestID string
	var oldest time.Time
	for k, exp := range s.sessions {
		if !exp.After(now) {
			delete(s.sessions, k)
			continue
		}
		if oldestID == "" || exp.Before(oldest) {
			oldestID, oldest = k, exp
		}
	}
	if len(s.sessions) >= maxSessions && oldestID != "" {
		delete(s.sessions, oldestID)
	}
	s.sessions[id] = now.Add(sessionTTL)
	return id, nil
}

func (s *sessionStore) valid(id string) bool {
	if len(id) != 2*sessionIDLength {
		return false
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	exp, ok := s.sessions[id]
	if !ok {
		return false
	}
	if !exp.After(s.now()) {
		delete(s.sessions, id)
		return false
	}
	return true
}

func (s *sessionStore) remove(id string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	delete(s.sessions, id)
}

// clear beendet alle Sitzungen (UI-Token gedreht).
func (s *sessionStore) clear() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.sessions = map[string]time.Time{}
}

func (a *API) sessionStore() *sessionStore {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.sessions == nil {
		a.sessions = newSessionStore()
	}
	return a.sessions
}

// uiSession sagt, ob die Anfrage eine gültige UI-Sitzung trägt.
func (a *API) uiSession(r *http.Request) bool {
	c, err := r.Cookie(uiCookie)
	return err == nil && a.sessionStore().valid(c.Value)
}

func setSessionCookie(w http.ResponseWriter, r *http.Request, value string, maxAge int) {
	http.SetCookie(w, &http.Cookie{
		Name:     uiCookie,
		Value:    value,
		Path:     "/",
		MaxAge:   maxAge,
		HttpOnly: true,
		Secure:   r.TLS != nil,
		SameSite: http.SameSiteStrictMode,
	})
}
