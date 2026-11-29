package app

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
	_ "time/tzdata" // Zeitzonen prüfen, auch ohne Systemdatenbank.

	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// ResetConfirm ist der wörtliche Bestätigungstext aus §9.4.
const ResetConfirm = "PROFIL LOESCHEN"

// ValidationError trägt eine Meldung je Feld. Die UI zeigt sie am Feld.
type ValidationError struct {
	Fields map[string]string
}

func (e *ValidationError) Error() string {
	parts := make([]string, 0, len(e.Fields))
	for _, k := range []string{"name", "server", "username", "password", "locale", "timezone", "proxy_id"} {
		if msg, ok := e.Fields[k]; ok {
			parts = append(parts, msg)
		}
	}
	return strings.Join(parts, " ")
}

func (e *ValidationError) add(field, msg string) {
	if e.Fields == nil {
		e.Fields = map[string]string{}
	}
	e.Fields[field] = msg
}

func (e *ValidationError) orNil() error {
	if len(e.Fields) == 0 {
		return nil
	}
	return e
}

var localeRe = regexp.MustCompile(`^[a-z]{2,3}(-[A-Z]{2})?$`)

// ProxyView ist ein Proxy ohne Passwort, nur mit der Angabe, ob eins gesetzt ist.
type ProxyView struct {
	store.Proxy
	HasPassword bool
}

func validateProxy(p *store.Proxy, password string) error {
	var v ValidationError
	p.Name = strings.TrimSpace(p.Name)
	p.Server = strings.TrimSpace(p.Server)
	p.Username = strings.TrimSpace(p.Username)
	if p.Name == "" || len([]rune(p.Name)) > 100 {
		v.add("name", "Name ist Pflicht (höchstens 100 Zeichen).")
	}
	if msg := checkProxyServer(p.Server); msg != "" {
		v.add("server", msg)
	}
	if len(p.Username) > 200 || strings.ContainsAny(p.Username, "\r\n") {
		v.add("username", "Benutzername ist zu lang oder enthält Zeilenumbrüche.")
	}
	if len(password) > 500 || strings.ContainsAny(password, "\r\n") {
		v.add("password", "Passwort ist zu lang oder enthält Zeilenumbrüche.")
	}
	return v.orNil()
}

func checkProxyServer(server string) string {
	const msg = "Server muss die Form scheme://host:port haben (http, https oder socks5), ohne Zugangsdaten und ohne Pfad."
	if server == "" || len(server) > 300 {
		return msg
	}
	u, err := url.Parse(server)
	if err != nil {
		return msg
	}
	switch u.Scheme {
	case "http", "https", "socks5":
	default:
		return msg
	}
	if u.User != nil {
		return "Zugangsdaten gehören nicht in die Server-Adresse. Benutzer und Passwort haben eigene Felder."
	}
	if (u.Path != "" && u.Path != "/") || u.RawQuery != "" || u.Fragment != "" || u.Opaque != "" {
		return msg
	}
	host, port, err := net.SplitHostPort(u.Host)
	if err != nil || host == "" {
		return msg
	}
	n, err := strconv.Atoi(port)
	if err != nil || n < 1 || n > 65535 {
		return msg
	}
	return ""
}

func (a *App) Proxies(ctx context.Context) ([]ProxyView, error) {
	list, err := a.Store.Proxies(ctx)
	if err != nil {
		return nil, err
	}
	sec, _ := secret.Load(a.SecretsPath)
	out := make([]ProxyView, 0, len(list))
	for _, p := range list {
		out = append(out, ProxyView{Proxy: p, HasPassword: sec.Proxies[strconv.FormatInt(p.ID, 10)].Password != ""})
	}
	return out, nil
}

func (a *App) ProxyView(ctx context.Context, id int64) (ProxyView, error) {
	p, err := a.Store.Proxy(ctx, id)
	if err != nil {
		return ProxyView{}, err
	}
	sec, _ := secret.Load(a.SecretsPath)
	return ProxyView{Proxy: p, HasPassword: sec.Proxies[strconv.FormatInt(id, 10)].Password != ""}, nil
}

// CreateProxy speichert die Zeile und das Passwort getrennt. Scheitert das
// Schreiben der Geheimnisdatei, wird die Zeile wieder entfernt.
func (a *App) CreateProxy(ctx context.Context, p store.Proxy, password string) (int64, error) {
	if err := validateProxy(&p, password); err != nil {
		return 0, err
	}
	id, err := a.Store.CreateProxy(ctx, p)
	if err != nil {
		return 0, err
	}
	if password != "" {
		if err := a.setProxyPassword(id, password, false); err != nil {
			_ = a.Store.DeleteProxy(ctx, id)
			return 0, err
		}
	}
	return id, nil
}

// UpdateProxy ändert die Zeile. Ein leeres Passwort lässt das gespeicherte,
// clearPassword entfernt es.
func (a *App) UpdateProxy(ctx context.Context, p store.Proxy, password string, clearPassword bool) error {
	if err := validateProxy(&p, password); err != nil {
		return err
	}
	if err := a.Store.UpdateProxy(ctx, p); err != nil {
		return err
	}
	if password != "" || clearPassword {
		return a.setProxyPassword(p.ID, password, clearPassword)
	}
	return nil
}

func (a *App) SetProxyPassword(ctx context.Context, id int64, password string) error {
	if _, err := a.Store.Proxy(ctx, id); err != nil {
		return err
	}
	p := store.Proxy{Name: "x", Server: "http://h:1"}
	if err := validateProxy(&p, password); err != nil {
		return err
	}
	return a.setProxyPassword(id, password, password == "")
}

func (a *App) DeleteProxy(ctx context.Context, id int64) error {
	if err := a.Store.DeleteProxy(ctx, id); err != nil {
		return err
	}
	return a.setProxyPassword(id, "", true)
}

func (a *App) setProxyPassword(id int64, password string, clear bool) error {
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	key := strconv.FormatInt(id, 10)
	if clear {
		delete(sec.Proxies, key)
	} else {
		sec.Proxies[key] = secret.ProxySecret{Password: password}
	}
	return secret.Save(a.SecretsPath, sec)
}

func (a *App) profileDir(id int64) string {
	return filepath.Join(a.DataDir, "profiles", strconv.FormatInt(id, 10))
}

func (a *App) validateProfile(ctx context.Context, p *store.BrowserProfile) error {
	var v ValidationError
	p.Name = strings.TrimSpace(p.Name)
	p.Locale = strings.TrimSpace(p.Locale)
	p.Timezone = strings.TrimSpace(p.Timezone)
	if p.Locale == "" {
		p.Locale = "de-DE"
	}
	if p.Timezone == "" {
		p.Timezone = "Europe/Berlin"
	}
	if p.Name == "" || len([]rune(p.Name)) > 100 {
		v.add("name", "Name ist Pflicht (höchstens 100 Zeichen).")
	}
	if !localeRe.MatchString(p.Locale) {
		v.add("locale", "Locale wie de-DE oder en-US.")
	}
	if p.Timezone == "Local" || !strings.Contains(p.Timezone, "/") && p.Timezone != "UTC" {
		v.add("timezone", "Zeitzone als IANA-Name, z. B. Europe/Berlin.")
	} else if _, err := time.LoadLocation(p.Timezone); err != nil {
		v.add("timezone", "Unbekannte Zeitzone.")
	}
	if p.ProxyID != 0 {
		if _, err := a.Store.Proxy(ctx, p.ProxyID); err != nil {
			v.add("proxy_id", "Proxy existiert nicht.")
		}
	}
	return v.orNil()
}

func (a *App) BrowserProfiles(ctx context.Context) ([]store.BrowserProfile, error) {
	return a.Store.BrowserProfiles(ctx)
}

func (a *App) BrowserProfile(ctx context.Context, id int64) (store.BrowserProfile, error) {
	return a.Store.BrowserProfile(ctx, id)
}

// CreateBrowserProfile legt Zeile und Verzeichnis {data}/profiles/{id} (0700) an.
func (a *App) CreateBrowserProfile(ctx context.Context, p store.BrowserProfile) (int64, error) {
	if err := a.validateProfile(ctx, &p); err != nil {
		return 0, err
	}
	id, err := a.Store.CreateBrowserProfile(ctx, p, a.profileDir)
	if err != nil {
		return 0, err
	}
	if err := os.MkdirAll(a.profileDir(id), 0o700); err != nil {
		_, _ = a.Store.DeleteBrowserProfile(ctx, id)
		return 0, err
	}
	return id, nil
}

func (a *App) UpdateBrowserProfile(ctx context.Context, p store.BrowserProfile) error {
	if err := a.validateProfile(ctx, &p); err != nil {
		return err
	}
	return a.Store.UpdateBrowserProfile(ctx, p)
}

// DeleteBrowserProfile löscht Zeile und Profilverzeichnis.
func (a *App) DeleteBrowserProfile(ctx context.Context, id int64) error {
	if a.portalBusyWith(id) {
		return fmt.Errorf("%w: das Profil ist in einer offenen Browser-Sitzung", store.ErrInUse)
	}
	p, err := a.Store.DeleteBrowserProfile(ctx, id)
	if err != nil {
		return err
	}
	return a.removeProfileDir(p.Dir, false)
}

// ResetBrowserProfile ist „Browserdaten löschen“ (§9.4): Sitzung beenden,
// Sperre lösen, nur {data}/profiles/{id}/ leeren. Bewerbungen, PDFs,
// Zugänge und Dedup bleiben.
func (a *App) ResetBrowserProfile(ctx context.Context, id int64, confirm string) error {
	if confirm != ResetConfirm {
		return ErrConfirmMissing
	}
	p, err := a.Store.BrowserProfile(ctx, id)
	if err != nil {
		return err
	}
	if a.Browser != nil {
		_ = a.Browser.PortalClose(ctx)
	}
	if a.Handover != nil {
		a.Handover.Stop()
	}
	a.portal.release()
	if err := a.removeProfileDir(p.Dir, true); err != nil {
		return err
	}
	// Cookies und Storage sind weg: Anmeldungen dieses Profils unbekannt.
	return a.Store.ResetPortalSessions(ctx, id, "user")
}

// ErrConfirmMissing heißt: der Bestätigungstext stimmt nicht.
var ErrConfirmMissing = errors.New("confirm_missing")

// removeProfileDir löscht nur unterhalb von {data}/profiles.
func (a *App) removeProfileDir(dir string, recreate bool) error {
	root := filepath.Join(a.DataDir, "profiles") + string(os.PathSeparator)
	clean := filepath.Clean(dir)
	if dir == "" || !strings.HasPrefix(clean+string(os.PathSeparator), root) || clean+string(os.PathSeparator) == root {
		return fmt.Errorf("profilverzeichnis %q liegt nicht unter %s", dir, root)
	}
	if err := os.RemoveAll(clean); err != nil {
		return err
	}
	if recreate {
		return os.MkdirAll(clean, 0o700)
	}
	return nil
}

// portalOpenRequest baut die Worker-Anfrage. Das Proxy-Passwort geht nur
// in diese Anfrage, nie in Logs oder Antworten.
func (a *App) portalOpenRequest(ctx context.Context, profileID int64, pageURL, consent string) (worker.PortalOpenRequest, error) {
	p, err := a.Store.BrowserProfile(ctx, profileID)
	if err != nil {
		return worker.PortalOpenRequest{}, err
	}
	req := worker.PortalOpenRequest{
		ProfileDir:      p.Dir,
		URL:             pageURL,
		Locale:          p.Locale,
		Timezone:        p.Timezone,
		Humanize:        p.Humanize,
		ConsentSelector: consent,
	}
	if p.ProxyID != 0 {
		px, err := a.Store.Proxy(ctx, p.ProxyID)
		if err != nil {
			return req, err
		}
		cfg := &worker.ProxyConfig{Server: px.Server, Username: px.Username}
		if sec, err := secret.Load(a.SecretsPath); err == nil {
			cfg.Password = sec.Proxies[strconv.FormatInt(px.ID, 10)].Password
		}
		req.Proxy = cfg
	}
	return req, nil
}
