package arbeitsagentur

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

const DefaultBaseURL = "https://rest.arbeitsagentur.de/jobboerse/jobsuche-service/pc/v5/jobs"

type Adapter struct {
	BaseURL string
	APIKey  string
	Client  *http.Client
}

func New() *Adapter {
	return &Adapter{
		BaseURL: DefaultBaseURL,
		APIKey:  "jobboerse-jobsuche",
		Client:  &http.Client{Timeout: 20 * time.Second},
	}
}

func (a *Adapter) ID() string { return "arbeitsagentur" }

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
		"facetten":    {"veroeffentlichtseit,arbeitszeit,arbeitsort"},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, a.BaseURL+"?"+values.Encode(), nil)
	if err != nil {
		return nil, false, err
	}
	req.Header.Set("Accept", "application/json")
	req.Header.Set("X-API-Key", a.APIKey)
	req.Header.Set("User-Agent", "SpamThatJob/0.1")

	resp, err := a.Client.Do(req)
	if err != nil {
		return nil, false, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return nil, false, fmt.Errorf("arbeitsagentur: %s: %s", resp.Status, strings.TrimSpace(string(body)))
	}

	var payload struct {
		Stellenangebote []struct {
			Beruf       string `json:"beruf"`
			Titel       string `json:"titel"`
			Refnr       string `json:"refnr"`
			Arbeitgeber string `json:"arbeitgeber"`
			ExterneURL  string `json:"externeUrl"`
			Arbeitsort  struct {
				Ort    string `json:"ort"`
				Region string `json:"region"`
				PLZ    string `json:"plz"`
			} `json:"arbeitsort"`
		} `json:"stellenangebote"`
		MaxErgebnisse int `json:"maxErgebnisse"`
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 8<<20)).Decode(&payload); err != nil {
		return nil, false, err
	}

	out := make([]source.Listing, 0, len(payload.Stellenangebote))
	for _, j := range payload.Stellenangebote {
		if j.Refnr == "" {
			continue
		}
		raw, _ := json.Marshal(j)
		loc := j.Arbeitsort.Ort
		if j.Arbeitsort.PLZ != "" {
			loc = j.Arbeitsort.PLZ + " " + loc
		}
		out = append(out, source.Listing{
			ExternalID:  j.Refnr,
			Title:       firstNonEmpty(j.Titel, j.Beruf),
			Company:     j.Arbeitgeber,
			Location:    strings.TrimSpace(loc),
			URL:         "https://www.arbeitsagentur.de/jobsuche/jobdetail/" + j.Refnr,
			ExternalURL: j.ExterneURL,
			RawJSON:     string(raw),
		})
	}
	done := len(out) == 0 || page*size >= payload.MaxErgebnisse
	return out, done, nil
}

// Enrich bleibt im HTTP-Adapter ohne Zugangsdaten. Die Detailseite ist
// JavaScript und gehört dem Worker.
func (a *Adapter) Enrich(ctx context.Context, job store.Job) (source.Detail, error) {
	return source.Detail{}, source.ErrNeedsHuman
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}
