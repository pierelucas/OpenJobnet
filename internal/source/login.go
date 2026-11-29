package source

import (
	"errors"
	"net/http"
	"net/url"
	"strings"
)

// ErrLoginRequired heißt: das Portal verlangt eine Anmeldung, die im
// Browser-Profil fehlt oder abgelaufen ist. Stelle und Lauf pausieren
// (`needs_login`), bis der Mensch sich im Handover angemeldet hat.
var ErrLoginRequired = errors.New("login required")

// LoginSpec beschreibt, wie der Worker eine Anmeldung erkennt. Die App
// speichert nie Zugangsdaten; der Mensch meldet sich im VNC selbst an, das
// Browser-Profil hält Cookies und Storage.
type LoginSpec struct {
	// URL ist die Seite, die der Login-Handover öffnet.
	URL string
	// CheckURL ist eine Seite, die nur angemeldet funktioniert. Leer: URL.
	CheckURL string
	// LoginURLPrefixes: landet der Browser auf einer dieser Adressen, ist
	// die Sitzung abgelaufen (Redirect auf Login).
	LoginURLPrefixes []string
	// LoginSelectors sind DOM-Marker einer Login-Wand.
	LoginSelectors []string
	// LoggedInSelector ist ein DOM-Marker, der nur angemeldet sichtbar ist.
	// Gesetzt heißt: ohne diesen Marker gilt die Sitzung als abgelaufen.
	LoggedInSelector string
	// ConsentRejectSelector lehnt nicht notwendige Cookies ab.
	ConsentRejectSelector string
}

// LoginProvider ist optional. Nur Portale, die eine Anmeldung brauchen,
// implementieren es.
type LoginProvider interface {
	Login() LoginSpec
}

// RequiresLogin sagt, ob ein Provider eine Anmeldung braucht.
func RequiresLogin(p Provider) bool {
	lp, ok := p.(LoginProvider)
	return ok && lp.Login().URL != ""
}

// LoginOf liefert die LoginSpec oder ok=false.
func LoginOf(p Provider) (LoginSpec, bool) {
	lp, ok := p.(LoginProvider)
	if !ok {
		return LoginSpec{}, false
	}
	s := lp.Login()
	if s.CheckURL == "" {
		s.CheckURL = s.URL
	}
	return s, s.URL != ""
}

// LoginExpiredHTTP ist die Erkennung für HTTP-Provider: 401 und 403 sowie
// ein Redirect auf eine Login-Adresse heißen „nicht (mehr) angemeldet“.
// finalURL ist die Adresse nach allen Redirects.
func LoginExpiredHTTP(status int, finalURL string, spec LoginSpec) bool {
	if status == http.StatusUnauthorized || status == http.StatusForbidden {
		return true
	}
	return MatchesLoginURL(finalURL, spec)
}

// MatchesLoginURL vergleicht ohne Query und Fragment.
func MatchesLoginURL(raw string, spec LoginSpec) bool {
	u, err := url.Parse(raw)
	if err != nil || raw == "" {
		return false
	}
	u.RawQuery, u.Fragment = "", ""
	s := strings.ToLower(u.String())
	for _, p := range spec.LoginURLPrefixes {
		if p != "" && strings.HasPrefix(s, strings.ToLower(p)) {
			return true
		}
	}
	return false
}
