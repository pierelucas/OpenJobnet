// Package eures ist der EURES-Kontaktweg für Stellen der Bundesagentur für
// Arbeit (ARCHITECTURE §6.4).
//
// Die BA meldet ihre Stellen an EURES, das europäische Jobportal. Die
// öffentliche EURES-API liefert zu einer Stelle die Ansprechperson mit
// E-Mail, die die BA auf ihrer eigenen Detailseite hinter einer
// Sicherheitsabfrage zeigt. Dieser Weg umgeht damit die Sicherheitsabfrage
// der BA. Juelz hat das am 29.11.2026 bewusst akzeptiert (AUDIT.md, R3b-2).
//
// Grenzen, die dieser Code hart einhält:
//
//   - Nur https://europa.eu/eures/api/jv-searchengine/public/jv/id/{id},
//     direkt und ohne Proxy, mit ehrlichem User-Agent, ohne Cookies, ohne
//     Token und ohne vorgetäuschte Header.
//   - Abstand zwischen zwei Anfragen mindestens MinInterval (10 s, so wie
//     `Crawl-delay: 10` in https://europa.eu/robots.txt).
//   - Tagesgrenze DailyLimit (Voreinstellung 50). Der Zähler liegt in der
//     Datenbank und übersteht einen Neustart.
//   - Bei 429, 5xx und 401 (EURES meldet sein Rate-Limit als 401) wartet der
//     Weg exponentiell (1 min bis 60 min, `Retry-After` hat Vorrang) und
//     wiederholt die Anfrage nicht selbst.
//   - Bei 403, bei HTML statt JSON oder bei einem Captcha-Hinweis ist der
//     Weg bis zum Neustart gesperrt (ErrBlocked). Er wird nicht umgangen.
//   - Es gilt die strenge Kontaktregel (internal/source/contacts.go): Die
//     Adresse einer Ansprechperson ist nur dann Bewerbungsadresse, wenn die
//     Bewerbungshinweise eine Bewerbung per E-Mail nennen.
//   - Zurück gehen nur E-Mail-Kontakte. Namen, Telefonnummern und das
//     EURES-JSON werden weder gespeichert noch geloggt.
package eures

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"mime"
	"net/http"
	"net/url"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
)

const (
	// BaseURL ist die öffentliche Detail-API von EURES.
	BaseURL = "https://europa.eu/eures/api/jv-searchengine/public/jv/id/"
	// UserAgent nennt das Programm ehrlich.
	UserAgent = "SpamThatJob/0.1 (EURES-Kontaktweg; privater Gebrauch)"
	// MinInterval folgt `Crawl-delay: 10` aus europa.eu/robots.txt.
	MinInterval = 10 * time.Second
	// DefaultDailyLimit begrenzt die Anfragen je Kalendertag.
	DefaultDailyLimit = 50
	backoffMin        = time.Minute
	backoffMax        = time.Hour
	maxBody           = 2 << 20
)

var (
	// ErrDailyLimit: Tagesgrenze erreicht, morgen wieder.
	ErrDailyLimit = errors.New("eures_daily_limit")
	// ErrBackoff: EURES hat gebremst (429/5xx/401); bis BackoffUntil keine Anfrage.
	ErrBackoff = errors.New("eures_backoff")
	// ErrBlocked: Sperre oder Captcha erkannt; der Weg bleibt bis zum Neustart zu.
	ErrBlocked = errors.New("eures_blocked")
	// ErrNotFound: Stelle bei EURES nicht (mehr) vorhanden.
	ErrNotFound = errors.New("eures_not_found")
	// ErrBadID: keine gültige BA-Referenz oder EURES-ID.
	ErrBadID = errors.New("eures_bad_id")
)

// Counter zählt Anfragen je Tag dauerhaft (Store).
type Counter interface {
	DailyCount(ctx context.Context, key, day string) (int, error)
	IncrementDaily(ctx context.Context, key, day string) (int, error)
}

// CounterKey ist der Schlüssel des Tageszählers in `settings`.
const CounterKey = "eures_requests"

// Client ist der EURES-Kontaktweg. Ein Client je Daemon; alle Anfragen laufen
// nacheinander.
type Client struct {
	HTTP        *http.Client
	BaseURL     string
	MinInterval time.Duration
	DailyLimit  int
	Counter     Counter
	Now         func() time.Time
	Sleep       func(ctx context.Context, d time.Duration) error

	// reqMu reiht Anfragen (auch das Warten) nacheinander; mu schützt nur
	// den Zustand, damit Snapshot während des Wartens nicht blockiert.
	reqMu        sync.Mutex
	mu           sync.Mutex
	last         time.Time
	backoffUntil time.Time
	backoffStep  int
	blocked      string
}

// New liefert einen Client mit den Voreinstellungen.
func New(counter Counter) *Client {
	return &Client{
		HTTP:        &http.Client{Timeout: 30 * time.Second},
		BaseURL:     BaseURL,
		MinInterval: MinInterval,
		DailyLimit:  DefaultDailyLimit,
		Counter:     counter,
	}
}

// State ist der Zustand für UI, API und MCP. Er enthält keine Stellendaten.
type State struct {
	RequestsToday int       `json:"requests_today"`
	DailyLimit    int       `json:"daily_limit"`
	BackoffUntil  time.Time `json:"backoff_until,omitempty"`
	Blocked       bool      `json:"blocked"`
	BlockReason   string    `json:"block_reason,omitempty"`
}

func (c *Client) now() time.Time {
	if c.Now != nil {
		return c.Now()
	}
	return time.Now()
}

func (c *Client) sleep(ctx context.Context, d time.Duration) error {
	if c.Sleep != nil {
		return c.Sleep(ctx, d)
	}
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
		return ctx.Err()
	case <-t.C:
		return nil
	}
}

func (c *Client) day() string { return c.now().Format("2006-01-02") }

func (c *Client) limit() int {
	if c.DailyLimit <= 0 {
		return DefaultDailyLimit
	}
	return c.DailyLimit
}

func (c *Client) interval() time.Duration {
	if c.MinInterval < MinInterval {
		// Nie schneller als der Crawl-delay, auch nicht per Konfiguration.
		return MinInterval
	}
	return c.MinInterval
}

// Snapshot liest den Zustand.
func (c *Client) Snapshot(ctx context.Context) State {
	c.mu.Lock()
	defer c.mu.Unlock()
	st := State{DailyLimit: c.limit(), Blocked: c.blocked != "", BlockReason: c.blocked}
	if c.now().Before(c.backoffUntil) {
		st.BackoffUntil = c.backoffUntil
	}
	if c.Counter != nil {
		st.RequestsToday, _ = c.Counter.DailyCount(ctx, CounterKey, c.day())
	}
	return st
}

var refnrRe = regexp.MustCompile(`^[0-9]{5}-[0-9A-Za-z]{6,20}-[A-Z]$`)
var idRe = regexp.MustCompile(`^[A-Za-z0-9_\-]{8,120}={0,2}$`)

// IDFromRefnr bildet die EURES-ID einer BA-Stelle: Base64 von „{refnr} 1“.
func IDFromRefnr(refnr string) (string, error) {
	refnr = strings.TrimSpace(refnr)
	if !refnrRe.MatchString(refnr) {
		return "", ErrBadID
	}
	return base64.RawStdEncoding.EncodeToString([]byte(refnr + " 1")), nil
}

// ValidID prüft eine EURES-ID aus einem Link (z. B. Mühlenkreis-Rahmen).
func ValidID(id string) bool { return idRe.MatchString(id) }

type vacancy struct {
	PreferredLanguage string             `json:"preferredLanguage"`
	JVProfiles        map[string]Profile `json:"jvProfiles"`
}

// Profile ist ein Sprachprofil der Stelle, nur mit den gelesenen Feldern.
type Profile struct {
	Description             string   `json:"description"`
	ApplicationInstructions []string `json:"applicationInstructions"`
	PersonContacts          []struct {
		Communications struct {
			Emails []struct {
				URI string `json:"uri"`
			} `json:"emails"`
		} `json:"communications"`
	} `json:"personContacts"`
}

// Contacts holt die Stelle und liefert die E-Mail-Kontakte (source=eures).
func (c *Client) Contacts(ctx context.Context, id string) ([]source.Contact, error) {
	if !ValidID(id) {
		return nil, ErrBadID
	}
	body, err := c.fetch(ctx, id)
	if err != nil {
		return nil, err
	}
	var v vacancy
	if err := json.Unmarshal(body, &v); err != nil {
		return nil, fmt.Errorf("eures: json: %w", errors.New("parse"))
	}
	p, ok := pickProfile(v)
	if !ok {
		return nil, nil
	}
	return ContactsFromProfile(p), nil
}

func pickProfile(v vacancy) (Profile, bool) {
	if p, ok := v.JVProfiles["de"]; ok {
		return p, true
	}
	if p, ok := v.JVProfiles[v.PreferredLanguage]; ok {
		return p, true
	}
	keys := make([]string, 0, len(v.JVProfiles))
	for k := range v.JVProfiles {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	if len(keys) == 0 {
		return Profile{}, false
	}
	return v.JVProfiles[keys[0]], true
}

var captchaRe = regexp.MustCompile(`(?i)captcha|are you a robot|access denied|request rejected`)

func (c *Client) fetch(ctx context.Context, id string) ([]byte, error) {
	c.reqMu.Lock()
	defer c.reqMu.Unlock()
	c.mu.Lock()
	blocked, until := c.blocked, c.backoffUntil
	c.mu.Unlock()
	if blocked != "" {
		return nil, ErrBlocked
	}
	if now := c.now(); now.Before(until) {
		return nil, ErrBackoff
	}
	if c.Counter != nil {
		n, err := c.Counter.DailyCount(ctx, CounterKey, c.day())
		if err != nil {
			return nil, err
		}
		if n >= c.limit() {
			return nil, ErrDailyLimit
		}
	}
	if !c.last.IsZero() {
		if wait := c.interval() - c.now().Sub(c.last); wait > 0 {
			if err := c.sleep(ctx, wait); err != nil {
				return nil, err
			}
		}
	}
	// Gezählt wird der Versuch, nicht der Erfolg.
	if c.Counter != nil {
		if _, err := c.Counter.IncrementDaily(ctx, CounterKey, c.day()); err != nil {
			return nil, err
		}
	}
	c.last = c.now()

	base := c.BaseURL
	if base == "" {
		base = BaseURL
	}
	u := strings.TrimRight(base, "/") + "/" + url.PathEscape(id) + "?requestLang=de"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", UserAgent)
	hc := c.HTTP
	if hc == nil {
		hc = http.DefaultClient
	}
	resp, err := hc.Do(req)
	if err != nil {
		return nil, fmt.Errorf("eures: %w", errors.New("network"))
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxBody))
	if err != nil {
		return nil, fmt.Errorf("eures: %w", errors.New("read"))
	}

	switch {
	case resp.StatusCode == http.StatusOK:
	case resp.StatusCode == http.StatusNotFound:
		return nil, ErrNotFound
	case resp.StatusCode == http.StatusTooManyRequests || resp.StatusCode == http.StatusUnauthorized || resp.StatusCode >= 500:
		c.mu.Lock()
		c.startBackoff(resp.Header.Get("Retry-After"))
		c.mu.Unlock()
		return nil, fmt.Errorf("%w: http %d", ErrBackoff, resp.StatusCode)
	case resp.StatusCode == http.StatusForbidden:
		c.block("http_403")
		return nil, fmt.Errorf("%w: http 403", ErrBlocked)
	default:
		return nil, fmt.Errorf("eures: http %d", resp.StatusCode)
	}
	mt, _, _ := mime.ParseMediaType(resp.Header.Get("Content-Type"))
	if mt != "application/json" {
		reason := "not_json"
		if captchaRe.Match(body) {
			reason = "captcha"
		}
		c.block(reason)
		return nil, fmt.Errorf("%w: %s", ErrBlocked, reason)
	}
	c.mu.Lock()
	c.backoffStep = 0
	c.mu.Unlock()
	return body, nil
}

func (c *Client) block(reason string) {
	c.mu.Lock()
	c.blocked = reason
	c.mu.Unlock()
}

// startBackoff setzt die Wartezeit (Aufrufer hält mu): exponentiell ab 1 min, höchstens 60 min;
// ein größeres Retry-After (Sekunden) hat Vorrang, gedeckelt auf 24 h.
func (c *Client) startBackoff(retryAfter string) {
	c.backoffStep++
	d := backoffMin << (c.backoffStep - 1)
	if d > backoffMax || d <= 0 {
		d = backoffMax
	}
	if s, err := strconv.Atoi(strings.TrimSpace(retryAfter)); err == nil && s > 0 {
		ra := time.Duration(s) * time.Second
		if ra > 24*time.Hour {
			ra = 24 * time.Hour
		}
		if ra > d {
			d = ra
		}
	}
	c.backoffUntil = c.now().Add(d)
}

var (
	blockTagRe = regexp.MustCompile(`(?i)<\s*(br|/p|/div|/li|/h[1-6]|/tr|/ul|/ol)\b[^>]*>`)
	tagRe      = regexp.MustCompile(`<[^>]+>`)
	spaceRe    = regexp.MustCompile(`[ \t\x{00a0}]+`)
	blankRunRe = regexp.MustCompile(`\n\s*\n\s*`)
)

func toText(s string) string {
	s = blockTagRe.ReplaceAllString(s, "\n\n")
	s = tagRe.ReplaceAllString(s, " ")
	s = html.UnescapeString(s)
	s = spaceRe.ReplaceAllString(s, " ")
	s = blankRunRe.ReplaceAllString(s, "\n\n")
	return strings.TrimSpace(s)
}

// ContactsFromProfile wendet die strenge Kontaktregel an:
//
//   - Die Adresse einer Ansprechperson (personContacts) ist nur dann
//     Bewerbungsadresse, wenn die Bewerbungshinweise eine Bewerbung per
//     E-Mail nennen (source.ApplicationByMail = MailYes; eine Verneinung
//     wie „keine Bewerbung per E-Mail“ zählt nicht). Dann ist der Kontext
//     „Bewerbungsverfahren: …“.
//     Sonst ist sie Ansprechperson (Kontakt ohne Bewerbungsflag).
//   - Adressen in Bewerbungshinweisen und Beschreibung zählen nach den
//     gemeinsamen Regeln (source.ExtractContacts).
//   - Höchstens eine Bewerbungsadresse; die Ansprechperson geht vor.
//   - Verneinen Hinweise oder Beschreibung den Mailweg, hat keine Adresse
//     ein Bewerbungsflag; sind sie widersprüchlich, gibt es keinen Kontakt
//     (source.GateContacts).
func ContactsFromProfile(p Profile) []source.Contact {
	instr := toText(strings.Join(p.ApplicationInstructions, "\n\n"))
	ctx := "Ansprechperson"
	if source.ApplicationByMail(instr) == source.MailYes {
		ctx = "Bewerbungsverfahren:\n" + instr
	}
	var cands []source.PageCandidate
	for _, pc := range p.PersonContacts {
		for _, e := range pc.Communications.Emails {
			if v := strings.TrimSpace(strings.TrimPrefix(e.URI, "mailto:")); v != "" {
				cands = append(cands, source.PageCandidate{Email: v, Context: ctx, Mailto: true})
			}
		}
	}
	out := source.ContactsFromCandidates(cands, "eures")
	desc := toText(p.Description)
	for _, text := range []string{instr, desc} {
		for _, c := range source.ExtractContacts(text, "eures") {
			out = merge(out, c)
		}
	}
	return source.GateContacts(out, source.ApplicationByMail(instr+"\n\n"+desc))
}

// merge hängt c an, ohne Duplikat und ohne zweite Bewerbungsadresse.
func merge(list []source.Contact, c source.Contact) []source.Contact {
	haveApp := false
	for _, x := range list {
		haveApp = haveApp || x.IsApplication
	}
	for i, x := range list {
		if x.Value == c.Value {
			if c.IsApplication && !haveApp {
				list[i].IsApplication = true
			}
			return list
		}
	}
	if c.IsApplication && haveApp {
		c.IsApplication = false
	}
	return append(list, c)
}
