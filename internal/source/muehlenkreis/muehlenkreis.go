// Package muehlenkreis ist der Provider für „Arbeit im Mühlenkreis“, die
// JobZENTRALE des Jobcenters Minden-Lübbecke (Technik: Jobnet.AG, jobNEWS).
//
// Beobachtet am 2026-11-29 (runde3/PORTAL-ANALYSE.md im Review-Ordner):
//   - Die Seite ist eine Vue-App. Suche über
//     GET /api/v1/jobnews/form_job_list?sid=mi&… (JSON, ohne Cookies und
//     ohne Login). Antwort: {"jobs": [[datum, id, titel, ort, firma, icons,
//     _, art, _, datum2, _], …], "amt": gesamt, "firms": …}. Seiten über
//     page und per_page.
//   - Orte über GET /api/v1/jobnews/location_query?sid=mi&q=… →
//     [{"id": "1206NW31", "name": "Minden-Lübbecke"}, …].
//   - Detail: GET /jobnet/ang/showangex.php?sid=mi&idang={id} ist ein
//     Rahmen. Das iframe „sh_top“ zeigt die Art:
//     page=top (eigenes Inserat, HTML mit festen IDs), jobshortview
//     (Fremdquelle mit Original-Link) oder europa.eu/eures (Stelle der BA
//     über EURES).
//   - Kein Login nötig. Login gibt es nur für Merklisten und Berater.
package muehlenkreis

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

const (
	ID             = "muehlenkreis"
	DefaultBaseURL = "https://www.arbeit-im-muehlenkreis.de"
	SID            = "mi"
	// DefaultLocationID ist der Kreis Minden-Lübbecke.
	DefaultLocationID = "1206NW31"
	// DefaultMinInterval: höfliche Abstände, eine Person, kein Crawler.
	DefaultMinInterval = 2 * time.Second
	maxBody            = 4 << 20
)

type Adapter struct {
	BaseURL     string
	Client      *http.Client
	MinInterval time.Duration

	mu   sync.Mutex
	last time.Time
	locs map[string]string // wo → location_id
}

func New() *Adapter {
	return &Adapter{
		BaseURL:     DefaultBaseURL,
		Client:      &http.Client{Timeout: 20 * time.Second},
		MinInterval: DefaultMinInterval,
	}
}

func (a *Adapter) ID() string { return ID }

func (a *Adapter) Info() source.Info {
	return source.Info{ID: ID, Name: "Arbeit im Mühlenkreis", CanSearch: true, CanEmail: true, NeedsLogin: false}
}

// Query ist query_json dieses Portals.
type queryJSON struct {
	Was        string `json:"was"`
	Wo         string `json:"wo"`
	LocationID string `json:"location_id"`
	UmkreisKM  int    `json:"umkreis_km"`
	Size       int    `json:"size"`
	MaxPages   int    `json:"max_pages"`
}

// ParseQuery: was (Volltext), wo (Ort oder PLZ, wird über location_query
// aufgelöst) oder location_id, umkreis_km, size (≤ 50), max_pages (≤ 5).
func (a *Adapter) ParseQuery(raw string) (source.Query, error) {
	var q queryJSON
	if err := json.Unmarshal([]byte(raw), &q); err != nil {
		return source.Query{}, err
	}
	out := source.Query{Was: strings.TrimSpace(q.Was), Wo: strings.TrimSpace(q.Wo), UmkreisKM: q.UmkreisKM, Size: q.Size, MaxPages: q.MaxPages}
	if q.LocationID != "" {
		out.Wo = "id:" + q.LocationID
	}
	if out.MaxPages <= 0 {
		out.MaxPages = 3
	}
	if out.MaxPages > 5 {
		out.MaxPages = 5
	}
	if out.Size <= 0 || out.Size > 50 {
		out.Size = 25
	}
	if out.UmkreisKM < 0 || out.UmkreisKM > 100 {
		out.UmkreisKM = 0
	}
	return out, nil
}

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

// HTTPError ist ein Status ungleich 200, ohne Antworttext.
type HTTPError struct{ Status int }

func (e *HTTPError) Error() string { return fmt.Sprintf("muehlenkreis: HTTP %d", e.Status) }

func (a *Adapter) get(ctx context.Context, path string, q url.Values, accept string) ([]byte, error) {
	if err := a.wait(ctx); err != nil {
		return nil, err
	}
	u := strings.TrimRight(a.BaseURL, "/") + path
	if len(q) > 0 {
		u += "?" + q.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", accept)
	req.Header.Set("Accept-Language", "de-DE,de;q=0.9")
	resp, err := a.Client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusTooManyRequests || resp.StatusCode == http.StatusServiceUnavailable {
		return nil, &HTTPError{Status: resp.StatusCode}
	}
	if resp.StatusCode != http.StatusOK {
		return nil, &HTTPError{Status: resp.StatusCode}
	}
	return io.ReadAll(io.LimitReader(resp.Body, maxBody))
}

// location löst „wo“ auf. Leer heißt: ganzer Kreis.
func (a *Adapter) location(ctx context.Context, wo string) (string, error) {
	if wo == "" {
		return DefaultLocationID, nil
	}
	if strings.HasPrefix(wo, "id:") {
		return strings.TrimPrefix(wo, "id:"), nil
	}
	a.mu.Lock()
	if id, ok := a.locs[strings.ToLower(wo)]; ok {
		a.mu.Unlock()
		return id, nil
	}
	a.mu.Unlock()
	body, err := a.get(ctx, "/api/v1/jobnews/location_query", url.Values{"sid": {SID}, "q": {wo}}, "application/json")
	if err != nil {
		return "", err
	}
	var list []struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	}
	if err := json.Unmarshal(body, &list); err != nil {
		return "", fmt.Errorf("location_query: %w", err)
	}
	if len(list) == 0 {
		return "", fmt.Errorf("muehlenkreis: Ort %q unbekannt", wo)
	}
	// Bevorzugt ein exakter Name, sonst der erste Treffer.
	id := list[0].ID
	for _, l := range list {
		if strings.EqualFold(strings.TrimSpace(l.Name), wo) {
			id = l.ID
			break
		}
	}
	a.mu.Lock()
	if a.locs == nil {
		a.locs = map[string]string{}
	}
	a.locs[strings.ToLower(wo)] = id
	a.mu.Unlock()
	return id, nil
}

type searchJSON struct {
	Jobs [][]json.RawMessage `json:"jobs"`
	Amt  int                 `json:"amt"`
}

func rawString(r json.RawMessage) string {
	var s string
	if json.Unmarshal(r, &s) == nil {
		return strings.TrimSpace(s)
	}
	var n json.Number
	if json.Unmarshal(r, &n) == nil {
		return n.String()
	}
	return ""
}

// Search liest eine Seite. Spalten: 0 Datum, 1 ID, 2 Titel, 3 Ort, 4 Firma.
func (a *Adapter) Search(ctx context.Context, q source.Query, page int) ([]source.Listing, bool, error) {
	if page < 1 {
		page = 1
	}
	loc, err := a.location(ctx, q.Wo)
	if err != nil {
		return nil, true, err
	}
	v := url.Values{
		"sid": {SID}, "jobnews_type": {"1"}, "profession_id": {""}, "location_id": {loc},
		"radius": {strconv.Itoa(q.UmkreisKM)}, "mode": {"AND"}, "qmode": {"2"},
		"start_education": {"0"}, "dejob": {"0"}, "recruit": {""},
		"page": {strconv.Itoa(page)}, "per_page": {strconv.Itoa(q.Size)},
	}
	if q.Was != "" {
		v.Set("fulltext", "1")
		v.Set("q", q.Was)
	} else {
		v.Set("fulltext", "0")
		v.Set("q", "")
	}
	body, err := a.get(ctx, "/api/v1/jobnews/form_job_list", v, "application/json")
	if err != nil {
		return nil, true, err
	}
	return parseSearch(body, a.BaseURL, page, q.Size)
}

func parseSearch(body []byte, base string, page, size int) ([]source.Listing, bool, error) {
	var res searchJSON
	if err := json.Unmarshal(body, &res); err != nil {
		return nil, true, fmt.Errorf("form_job_list: %w", err)
	}
	out := make([]source.Listing, 0, len(res.Jobs))
	for _, row := range res.Jobs {
		if len(row) < 5 {
			continue
		}
		id := rawString(row[1])
		if _, err := strconv.ParseInt(id, 10, 64); err != nil || id == "" {
			continue
		}
		raw, _ := json.Marshal(row)
		out = append(out, source.Listing{
			ExternalID: id,
			Title:      html.UnescapeString(rawString(row[2])),
			Location:   html.UnescapeString(rawString(row[3])),
			Company:    html.UnescapeString(rawString(row[4])),
			URL:        strings.TrimRight(base, "/") + "/" + id,
			RawJSON:    string(raw),
		})
	}
	done := len(res.Jobs) < size || page*size >= res.Amt
	return out, done, nil
}

var (
	topFrameRe  = regexp.MustCompile(`(?is)<iframe[^>]*name="sh_top"[^>]*src="([^"]+)"`)
	topFrameRe2 = regexp.MustCompile(`(?is)<iframe[^>]*src="([^"]+)"[^>]*name="sh_top"`)
	euresIDRe   = regexp.MustCompile(`jv-details/([A-Za-z0-9_\-=]+)`)
)

// Detailarten aus dem Rahmen.
const (
	kindOwn       = "own"       // Inserat beim Jobcenter, HTML mit Kontaktblock
	kindShortview = "shortview" // Fremdquelle, nur Original-Link
	kindEURES     = "eures"     // Stelle der BA über EURES
	kindUnknown   = "unknown"
)

func frameKind(frame string) (kind, src string) {
	m := topFrameRe.FindStringSubmatch(frame)
	if m == nil {
		m = topFrameRe2.FindStringSubmatch(frame)
	}
	if m == nil {
		return kindUnknown, ""
	}
	src = html.UnescapeString(m[1])
	switch {
	case strings.Contains(src, "europa.eu/eures"):
		return kindEURES, src
	case strings.Contains(src, "/jobshortview/"):
		return kindShortview, src
	case strings.Contains(src, "showangex.php") && strings.Contains(src, "page=top"):
		return kindOwn, src
	}
	return kindUnknown, src
}

type detailJSON struct {
	Kind        string `json:"kind"`
	BARefnr     string `json:"ba_refnr,omitempty"`
	OriginalURL string `json:"original_url,omitempty"`
}

// Enrich holt den Rahmen und je nach Art das Inserat oder den Original-Link.
// EURES-Stellen (BA) werden nicht über den Jobnet-Proxy ausgelesen; der
// Provider gibt nur BA-Referenz und EURES-ID weiter (§6.2, §6.4).
func (a *Adapter) Enrich(ctx context.Context, job store.Job) (source.Detail, error) {
	if _, err := strconv.ParseInt(job.ExternalID, 10, 64); err != nil {
		return source.Detail{}, fmt.Errorf("muehlenkreis: ungültige ID %q", job.ExternalID)
	}
	frame, err := a.get(ctx, "/jobnet/ang/showangex.php", url.Values{"sid": {SID}, "idang": {job.ExternalID}}, "text/html")
	if err != nil {
		return source.Detail{}, err
	}
	kind, src := frameKind(string(frame))
	d := source.Detail{Title: job.Title, Company: job.Company, Location: job.Location, URL: job.URL}
	meta := detailJSON{Kind: kind}
	switch kind {
	case kindEURES:
		// Kontakte holt der EURES-Kontaktweg der App (§6.4), nicht der
		// Jobnet-Proxy aus dem Rahmen.
		meta.BARefnr = baRefnr(src)
		d.BARefnr = meta.BARefnr
		if m := euresIDRe.FindStringSubmatch(src); m != nil {
			d.EURESID = m[1]
		}
	case kindShortview:
		body, err := a.get(ctx, "/jobnet/jobshortview/"+job.ExternalID, url.Values{"sid": {SID}, "no_header_sv": {""}, "notespec": {"0"}}, "text/html")
		if err != nil {
			return source.Detail{}, err
		}
		meta.OriginalURL = originalLink(string(body))
		d.ExternalURL = meta.OriginalURL
	case kindOwn:
		body, err := a.get(ctx, "/jobnet/ang/showangex.php", url.Values{"idang": {job.ExternalID}, "notespec": {"0"}, "sid": {SID}, "page": {"top"}}, "text/html")
		if err != nil {
			return source.Detail{}, err
		}
		d.Contacts = ContactsFromAd(string(body))
	default:
		return source.Detail{}, errors.New("muehlenkreis: unbekannte Detailart")
	}
	raw, _ := json.Marshal(meta)
	d.RawJSON = string(raw)
	return d, nil
}

// baRefnr liest die BA-Referenznummer aus der EURES-ID (Base64 von
// „{refnr} {version}“).
func baRefnr(src string) string {
	m := euresIDRe.FindStringSubmatch(src)
	if m == nil {
		return ""
	}
	id := strings.TrimRight(m[1], "=")
	b, err := base64.RawStdEncoding.DecodeString(id)
	if err != nil {
		if b, err = base64.RawURLEncoding.DecodeString(id); err != nil {
			return ""
		}
	}
	ref, _, _ := strings.Cut(string(b), " ")
	if !regexp.MustCompile(`^[0-9A-Za-z\-]{5,40}$`).MatchString(ref) {
		return ""
	}
	return ref
}

var originalLinkRe = regexp.MustCompile(`(?is)Original-Link:.*?<a[^>]*href="(https?://[^"]+)"`)

func originalLink(body string) string {
	m := originalLinkRe.FindStringSubmatch(body)
	if m == nil {
		return ""
	}
	u := html.UnescapeString(m[1])
	pu, err := url.Parse(u)
	if err != nil || pu.Host == "" {
		return ""
	}
	return u
}

func (a *Adapter) DetailPage(store.Job) source.PageSpec { return source.PageSpec{} }

func (a *Adapter) ContactsFromPage(cands []source.PageCandidate) []source.Contact {
	return source.ContactsFromCandidates(cands, "page")
}
