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

type loginOnly struct{ apiOnly }

func (loginOnly) Info() source.Info {
	return source.Info{ID: "arbeitsagentur", NeedsLogin: true}
}
func (loginOnly) Login() source.LoginSpec {
	return source.LoginSpec{URL: "https://portal.example/login"}
}

func TestQueueStatusReportsExpiredLogin(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "t.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()
	sp := filepath.Join(dir, "secrets.json")
	_ = secret.Ensure(sp)
	a := &app.App{Store: st, DataDir: dir, SecretsPath: sp, Sources: source.NewRegistry(loginOnly{})}
	bp, err := a.CreateBrowserProfile(ctx, store.BrowserProfile{Name: "P", Locale: "de-DE", Timezone: "Europe/Berlin"})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := st.SetPortalSession(ctx, "arbeitsagentur", bp, "expired", "http", "daemon"); err != nil {
		t.Fatal(err)
	}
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
	if !strings.Contains(cs.InitializeResult().Instructions, "needs_login") {
		t.Fatal("instructions do not mention needs_login")
	}
	res, err := cs.CallTool(ctx, &sdk.CallToolParams{Name: "queue_status", Arguments: map[string]any{}})
	if err != nil || res.IsError {
		t.Fatalf("call = %+v %v", res, err)
	}
	b, _ := json.Marshal(res.StructuredContent)
	var out queueStatusOut
	_ = json.Unmarshal(b, &out)
	if len(out.LoginRequired) != 1 || out.LoginRequired[0].BrowserProfileID != bp || out.LoginPath != "/portals" {
		t.Fatalf("queue_status = %s", b)
	}
}
