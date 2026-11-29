package httpapi

import (
	"context"
	"encoding/json"
	"net/http"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/source/arbeitsagentur"
	"github.com/pierelucas/SpamThatJob/internal/source/muehlenkreis"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func TestSearchProfilesAndRunPortal(t *testing.T) {
	api, srv := newTestAPI(t)
	ctx := context.Background()
	api.App.Sources = source.NewRegistry(arbeitsagentur.New(), muehlenkreis.New())
	if err := api.App.Store.SyncPortals(ctx, []store.PortalInfo{{ID: "muehlenkreis", Name: "Mühlenkreis", CanSearch: true}}); err != nil {
		t.Fatal(err)
	}
	resp := bearerDo(t, http.MethodPost, srv.URL+"/api/search-profiles", `{"portal_id":"muehlenkreis","name":"Erzieher Minden","query":{"was":"Erzieher","wo":"Minden"}}`)
	var out struct {
		ID int64 `json:"id"`
	}
	_ = json.NewDecoder(resp.Body).Decode(&out)
	resp.Body.Close()
	if resp.StatusCode != http.StatusCreated || out.ID == 0 {
		t.Fatalf("create = %d", resp.StatusCode)
	}
	g := bearerDo(t, http.MethodGet, srv.URL+"/api/search-profiles", "")
	var list []struct {
		ID       int64          `json:"id"`
		PortalID string         `json:"portal_id"`
		Query    map[string]any `json:"query"`
	}
	_ = json.NewDecoder(g.Body).Decode(&list)
	g.Body.Close()
	found := false
	for _, p := range list {
		if p.ID == out.ID && p.PortalID == "muehlenkreis" && p.Query["was"] == "Erzieher" {
			found = true
		}
	}
	if !found {
		t.Fatalf("GET /api/search-profiles = %+v", list)
	}
	for _, bad := range []string{
		`{"portal_id":"nope","name":"x","query":{}}`,
		`{"portal_id":"muehlenkreis","name":"","query":{}}`,
		`{"portal_id":"muehlenkreis","name":"x","query":"kein objekt"}`,
	} {
		r := bearerDo(t, http.MethodPost, srv.URL+"/api/search-profiles", bad)
		r.Body.Close()
		if r.StatusCode != http.StatusBadRequest {
			t.Errorf("%s = %d", bad, r.StatusCode)
		}
	}
	// Profil des einen Portals mit dem anderen Portal: abgelehnt.
	r := bearerDo(t, http.MethodPost, srv.URL+"/api/runs", `{"portal_id":"arbeitsagentur","search_profile_id":`+itoa64(out.ID)+`,"mode":"search"}`)
	r.Body.Close()
	if r.StatusCode != http.StatusBadRequest {
		t.Fatalf("mismatch run = %d", r.StatusCode)
	}
	// Ohne Portal: das Portal kommt aus dem Profil.
	r = bearerDo(t, http.MethodPost, srv.URL+"/api/runs", `{"search_profile_id":`+itoa64(out.ID)+`,"mode":"search"}`)
	r.Body.Close()
	if r.StatusCode != http.StatusCreated {
		t.Fatalf("run = %d", r.StatusCode)
	}
	run, ok, _ := api.App.Store.ActiveRun(ctx)
	if !ok || run.PortalID != "muehlenkreis" {
		t.Fatalf("run = %+v", run)
	}
}

func itoa64(n int64) string {
	b, _ := json.Marshal(n)
	return string(b)
}
