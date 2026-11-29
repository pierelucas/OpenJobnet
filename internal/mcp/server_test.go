package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"testing"

	sdk "github.com/modelcontextprotocol/go-sdk/mcp"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type apiOnly struct{}

func (apiOnly) ID() string                              { return "arbeitsagentur" }
func (apiOnly) Info() source.Info                       { return source.Info{ID: "arbeitsagentur"} }
func (apiOnly) ParseQuery(string) (source.Query, error) { return source.Query{}, nil }
func (apiOnly) Search(context.Context, source.Query, int) ([]source.Listing, bool, error) {
	return nil, true, nil
}
func (apiOnly) Enrich(_ context.Context, j store.Job) (source.Detail, error) {
	if j.ExternalID == "mail" {
		return source.Detail{Contacts: []source.Contact{{Kind: "email", Value: "jobs@firma.example", Source: "api", IsApplication: true}}}, nil
	}
	return source.Detail{}, nil
}
func (apiOnly) DetailPage(store.Job) source.PageSpec                     { return source.PageSpec{} }
func (apiOnly) ContactsFromPage([]source.PageCandidate) []source.Contact { return nil }

func TestJobsEnrichTool(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	sp := filepath.Join(dir, "secrets.json")
	_ = secret.Ensure(sp)
	a := &app.App{Store: st, DataDir: dir, SecretsPath: sp, Sources: source.NewRegistry(apiOnly{})}
	withMail, _ := st.InsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "mail"})
	without, _ := st.InsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "none"})

	s := New(a, nil, nil, "test")
	ct, stt := sdk.NewInMemoryTransports()
	if _, err := s.srv.Connect(ctx, stt, nil); err != nil {
		t.Fatal(err)
	}
	cs, err := sdk.NewClient(&sdk.Implementation{Name: "t"}, nil).Connect(ctx, ct, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer cs.Close()

	tools, err := cs.ListTools(ctx, nil)
	if err != nil {
		t.Fatal(err)
	}
	found := false
	for _, tool := range tools.Tools {
		if tool.Name == "jobs_enrich" {
			found = true
		}
	}
	if !found {
		t.Fatal("jobs_enrich not registered")
	}

	res, err := cs.CallTool(ctx, &sdk.CallToolParams{Name: "jobs_enrich", Arguments: map[string]any{"ids": []int64{withMail, without}}})
	if err != nil || res.IsError {
		t.Fatalf("call = %+v, %v", res, err)
	}
	b, _ := json.Marshal(res.StructuredContent)
	var out enrichOut
	if err := json.Unmarshal(b, &out); err != nil {
		t.Fatal(err)
	}
	if len(out.Results) != 2 || out.Results[0].Status != "ready" || out.Results[1].Status != "needs_contact" {
		t.Fatalf("results = %+v", out.Results)
	}
	ev, _ := st.Events(ctx, "job", withMail)
	if len(ev) == 0 || ev[0].Actor != "agent" {
		t.Fatalf("events = %+v", ev)
	}
}
