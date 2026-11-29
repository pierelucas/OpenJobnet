// Package arbeitsagentur ist der Provider für die Jobbörse der Bundesagentur
// für Arbeit. Er nutzt nur den öffentlichen Client-Header, keine Cookies.
package arbeitsagentur

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// Beobachtet am 2026-11-29 gegen die live API:
//   - GET pc/v5/jobs antwortet 403 "No match found for request".
//   - GET pc/v6/jobs antwortet 200, Liste in `ergebnisliste`, Kennung in
//     `referenznummer`, Titel in `stellenangebotsTitel`, Firma in `firma`,
//     Ort in `stellenlokationen[].adresse`, ATS-Link in `externeURL`.
//   - GET pc/v4/jobdetails/{base64(refnr)} antwortet 200 mit dem Detail.
//     v2, v3, v5 und v6 der Detailroute antworten 403.
//     Das Detail hat kein Kontaktfeld. Adressen stehen, wenn überhaupt, im
//     Freitext `stellenangebotsBeschreibung`.
const (
	DefaultBaseURL    = "https://rest.arbeitsagentur.de/jobboerse/jobsuche-service/pc/v6/jobs"
	DefaultDetailURL  = "https://rest.arbeitsagentur.de/jobboerse/jobsuche-service/pc/v4/jobdetails"
	DetailPageBaseURL = "https://www.arbeitsagentur.de/jobsuche/jobdetail/"
	// DefaultMinInterval ist der Mindestabstand zwischen zwei Requests an die
	// BA. Ein Lauf ist eine Person, kein Crawler.
	DefaultMinInterval = 1500 * time.Millisecond
)

type Adapter struct {
	BaseURL     string
	DetailURL   string
	APIKey      string
	Client      *http.Client
	MinInterval time.Duration

	mu   sync.Mutex
	last time.Time
}

func New() *Adapter {
	return &Adapter{
		BaseURL:     DefaultBaseURL,
		DetailURL:   DefaultDetailURL,
		APIKey:      "jobboerse-jobsuche",
		Client:      &http.Client{Timeout: 20 * time.Second},
		MinInterval: DefaultMinInterval,
	}
}

func (a *Adapter) ID() string { return "arbeitsagentur" }

func (a *Adapter) Info() source.Info {
	return source.Info{ID: "arbeitsagentur", Name: "Arbeitsagentur", CanSearch: true, CanEmail: true, NeedsLogin: false}
}

// ParseQuery liest query_json nach ARCHITECTURE §4.2.
func (a *Adapter) ParseQuery(queryJSON string) (source.Query, error) {
	var q struct {
		Was       string `json:"was"`
		Wo        string `json:"wo"`
		UmkreisKM int    `json:"umkreis_km"`
		Size      int    `json:"size"`
		MaxPages  int    `json:"max_pages"`
	}
	if err := json.Unmarshal([]byte(queryJSON), &q); err != nil {
		return source.Query{}, err
	}
	out := source.Query{Was: q.Was, Wo: q.Wo, UmkreisKM: q.UmkreisKM, Size: q.Size, MaxPages: q.MaxPages}
	if out.MaxPages <= 0 {
		out.MaxPages = 3
	}
	if out.Size <= 0 || out.Size > 100 {
		out.Size = 25
	}
	if out.UmkreisKM < 0 {
		out.UmkreisKM = 0
	}
	return out, nil
}

// wait hält den Mindestabstand zwischen Requests ein.
func (a *Adapter) wait(ctx context.Context) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.MinInterval > 0 && !a.last.IsZero() {
		if d := a.MinInterval - time.Since(a.last); d > 0 {
			t := time.NewTimer(d)
			defer t.Stop()
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-t.C:
			}
		}
	}
	a.last = time.Now()
	return nil
}

func (a *Adapter) get(ctx context.Context, u string, limit int64) ([]byte, error) {
	if err := a.wait(ctx); err != nil {
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("X-API-Key", a.APIKey)
	req.Header.Set("User-Agent", "SpamThatJob/0.1")
	client := a.Client
	if client == nil {
		client = http.DefaultClient
	}
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return nil, &HTTPError{Status: resp.StatusCode, Body: strings.TrimSpace(string(body))}
	}
	return io.ReadAll(io.LimitReader(resp.Body, limit))
}

// HTTPError ist eine Nicht-200-Antwort der BA.
type HTTPError struct {
	Status int
	Body   string
}

func (e *HTTPError) Error() string {
	return fmt.Sprintf("arbeitsagentur: HTTP %d: %s", e.Status, e.Body)
}

type adresse struct {
	PLZ    string `json:"plz"`
	Ort    string `json:"ort"`
	Region string `json:"region"`
}

type listingJSON struct {
	// v6
	Referenznummer      string `json:"referenznummer"`
	StellenangebotTitel string `json:"stellenangebotsTitel"`
	Firma               string `json:"firma"`
	Hauptberuf          string `json:"hauptberuf"`
	ExterneURL          string `json:"externeURL"`
	Stellenlokationen   []struct {
		Adresse adresse `json:"adresse"`
	} `json:"stellenlokationen"`
	// v5 (bis Ende 2026), bleibt lesbar für Altbestände und Fixtures
	Refnr        string  `json:"refnr"`
	Titel        string  `json:"titel"`
	Beruf        string  `json:"beruf"`
	Arbeitgeber  string  `json:"arbeitgeber"`
	ExterneURLv5 string  `json:"externeUrl"`
	Arbeitsort   adresse `json:"arbeitsort"`
}

func (l listingJSON) refnr() string { return firstNonEmpty(l.Referenznummer, l.Refnr) }

func (l listingJSON) location() string {
	ad := l.Arbeitsort
	if len(l.Stellenlokationen) > 0 {
		ad = l.Stellenlokationen[0].Adresse
	}
	return strings.TrimSpace(strings.TrimSpace(ad.PLZ + " " + ad.Ort))
}

func (a *Adapter) Search(ctx context.Context, q source.Query, page int) ([]source.Listing, bool, error) {
	if page < 1 {
		page = 1
	}
	size := q.Size
	if size <= 0 {
		size = 25
	}
	values := url.Values{
		"angebotsart": {"1"},
		"was":         {q.Was},
		"wo":          {q.Wo},
		"umkreis":     {strconv.Itoa(q.UmkreisKM)},
		"page":        {strconv.Itoa(page)},
		"size":        {strconv.Itoa(size)},
		"pav":         {"false"},
	}
	body, err := a.get(ctx, a.BaseURL+"?"+values.Encode(), 8<<20)
	if err != nil {
		return nil, false, err
	}
	var payload struct {
		Ergebnisliste   []json.RawMessage `json:"ergebnisliste"`
		Stellenangebote []json.RawMessage `json:"stellenangebote"`
		MaxErgebnisse   int               `json:"maxErgebnisse"`
	}
	if err := json.Unmarshal(body, &payload); err != nil {
		return nil, false, fmt.Errorf("arbeitsagentur: %w", err)
	}
	items := payload.Ergebnisliste
	if len(items) == 0 {
		items = payload.Stellenangebote
	}
	out := make([]source.Listing, 0, len(items))
	for _, raw := range items {
		var j listingJSON
		if err := json.Unmarshal(raw, &j); err != nil {
			continue
		}
		ref := j.refnr()
		if ref == "" {
			continue
		}
		out = append(out, source.Listing{
			ExternalID:  ref,
			Title:       firstNonEmpty(j.StellenangebotTitel, j.Titel, j.Hauptberuf, j.Beruf),
			Company:     firstNonEmpty(j.Firma, j.Arbeitgeber),
			Location:    j.location(),
			URL:         DetailPageBaseURL + url.PathEscape(ref),
			ExternalURL: firstNonEmpty(j.ExterneURL, j.ExterneURLv5),
			RawJSON:     string(raw),
		})
	}
	done := len(out) == 0 || page*size >= payload.MaxErgebnisse
	return out, done, nil
}

// detailPath kodiert die Referenznummer wie die BA-App: Base64 der refnr.
func detailPath(refnr string) string {
	return url.PathEscape(base64.StdEncoding.EncodeToString([]byte(refnr)))
}

// Enrich holt das JSON-Detail und liest Adressen aus der Beschreibung. Der
// Browserweg gehört dem Worker, nicht diesem Adapter.
func (a *Adapter) Enrich(ctx context.Context, job store.Job) (source.Detail, error) {
	if job.ExternalID == "" {
		return source.Detail{}, errors.New("arbeitsagentur: Stelle ohne refnr")
	}
	base := a.DetailURL
	if base == "" {
		base = DefaultDetailURL
	}
	body, err := a.get(ctx, strings.TrimRight(base, "/")+"/"+detailPath(job.ExternalID), 4<<20)
	if err != nil {
		return source.Detail{}, err
	}
	d, err := parseDetail(body)
	if err == nil && d.BARefnr == "" {
		d.BARefnr = job.ExternalID
	}
	return d, err
}

func parseDetail(body []byte) (source.Detail, error) {
	var d struct {
		listingJSON
		Beschreibung string `json:"stellenangebotsBeschreibung"`
	}
	if err := json.Unmarshal(body, &d); err != nil {
		return source.Detail{}, fmt.Errorf("arbeitsagentur detail: %w", err)
	}
	ref := d.refnr()
	out := source.Detail{
		Title:       firstNonEmpty(d.StellenangebotTitel, d.Titel, d.Hauptberuf),
		Company:     firstNonEmpty(d.Firma, d.Arbeitgeber),
		Location:    d.location(),
		ExternalURL: firstNonEmpty(d.ExterneURL, d.ExterneURLv5),
		RawJSON:     string(body),
		Contacts:    source.ExtractContacts(d.Beschreibung, "api"),
	}
	if ref != "" {
		out.URL = DetailPageBaseURL + url.PathEscape(ref)
		out.BARefnr = ref
	}
	return out, nil
}

// DetailPage nutzt die beobachteten Kennungen der BA-Detailseite
// (2026-11-29): Kontaktblock `#jobdetails-kontaktdaten-block` mit der
// Überschrift „Informationen zur Bewerbung“; davor steht eine
// Sicherheitsabfrage (`#captchaForm`). Der Cookie-Hinweis wird mit „Alle
// Cookies ablehnen“ geschlossen.
func (a *Adapter) DetailPage(job store.Job) source.PageSpec {
	if job.ExternalID == "" {
		return source.PageSpec{}
	}
	return source.PageSpec{
		URL:                   DetailPageBaseURL + url.PathEscape(job.ExternalID),
		ConsentRejectSelector: `button[data-testid="bahf-cookie-disclaimer-btn-ablehnen"]`,
		ContactSelector:       "#jobdetails-kontaktdaten-block",
		ContactHeading:        "Informationen zur Bewerbung",
	}
}

// ApplicationHint liefert die Stellenbeschreibung aus dem Detail-JSON
// (source.ApplicationHinter).
func (a *Adapter) ApplicationHint(detailJSON string) string {
	var d struct {
		Beschreibung string `json:"stellenangebotsBeschreibung"`
	}
	if json.Unmarshal([]byte(detailJSON), &d) != nil {
		return ""
	}
	return d.Beschreibung
}

func (a *Adapter) ContactsFromPage(cands []source.PageCandidate) []source.Contact {
	return source.ContactsFromCandidates(cands, "page")
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
	}
	return ""
}

var _ source.Provider = (*Adapter)(nil)
