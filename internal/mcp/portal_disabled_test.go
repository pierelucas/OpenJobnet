package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"

	sdk "github.com/modelcontextprotocol/go-sdk/mcp"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func toolText(res *sdk.CallToolResult) string {
	var b strings.Builder
	for _, c := range res.Content {
		if t, ok := c.(*sdk.TextContent); ok {
			b.WriteString(t.Text)
		}
	}
	raw, _ := json.Marshal(res.StructuredContent)
	b.Write(raw)
	return b.String()
}

// MCP-Weg (§4.1): search_run, queue_resume und jobs_enrich melden
// portal_disabled; nichts startet.
func TestDisabledPortalMCP(t *testing.T) {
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
	profile, _ := st.CreateSearchProfile(ctx, "arbeitsagentur", "p", `{}`)
	runID, _ := st.CreateRun(ctx, "arbeitsagentur", profile, "search", 0, 0)
	if err := a.SetPortalEnabled(ctx, "arbeitsagentur", false, "user"); err != nil {
		t.Fatal(err)
	}
	jobID, _ := st.InsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "mail"})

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
	if !strings.Contains(cs.InitializeResult().Instructions, "portal_disabled") {
		t.Fatal("instructions lack portal_disabled")
	}

	for _, call := range []struct {
		name string
		args map[string]any
	}{
		{"search_run", map[string]any{"portal_id": "arbeitsagentur", "search_profile_id": profile, "mode": "search"}},
		{"queue_resume", map[string]any{}},
	} {
		res, err := cs.CallTool(ctx, &sdk.CallToolParams{Name: call.name, Arguments: call.args})
		if err != nil {
			t.Fatal(err)
		}
		if !res.IsError || !strings.Contains(toolText(res), "ausgeschaltet") {
			t.Fatalf("%s = %+v %s", call.name, res, toolText(res))
		}
	}
	if run, _ := st.Run(ctx, runID); run.Status != "paused" {
		t.Fatalf("run = %s", run.Status)
	}
	res, err := cs.CallTool(ctx, &sdk.CallToolParams{Name: "jobs_enrich", Arguments: map[string]any{"ids": []int64{jobID}}})
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(toolText(res), "portal_disabled") {
		t.Fatalf("enrich = %s", toolText(res))
	}
	if job, _ := st.Job(ctx, jobID); job.Status != "found" {
		t.Fatalf("job = %s", job.Status)
	}
	qs, err := cs.CallTool(ctx, &sdk.CallToolParams{Name: "queue_status", Arguments: map[string]any{}})
	if err != nil || qs.IsError {
		t.Fatalf("queue_status = %+v %v", qs, err)
	}
	if !strings.Contains(toolText(qs), `"portals_disabled":["arbeitsagentur"]`) {
		t.Fatalf("queue_status = %s", toolText(qs))
	}
}
