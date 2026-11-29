package run

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type fakeSource struct{}

func (fakeSource) ID() string { return "arbeitsagentur" }
func (fakeSource) Search(ctx context.Context, q source.Query, page int) ([]source.Listing, bool, error) {
	return nil, true, nil
}
func (fakeSource) Enrich(ctx context.Context, job store.Job) (source.Detail, error) {
	return source.Detail{}, source.ErrNeedsHuman
}
func (fakeSource) Info() source.Info { return source.Info{ID: "arbeitsagentur", Name: "Fake"} }
func (fakeSource) ParseQuery(s string) (source.Query, error) {
	return source.Query{MaxPages: 1, Size: 25}, nil
}
func (fakeSource) DetailPage(store.Job) source.PageSpec { return source.PageSpec{} }
func (fakeSource) ContactsFromPage([]source.PageCandidate) []source.Contact {
	return nil
}

type fakePrinter struct{}

func (fakePrinter) Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error {
	return os.WriteFile(pdfPath, []byte("%PDF-1.7\n"), 0o600)
}

func TestRunnerGenerateDraftsApplication(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	secretsPath := filepath.Join(dir, "secrets.json")
	if err := secret.Ensure(secretsPath); err != nil {
		t.Fatal(err)
	}
	sec, _ := secret.Load(secretsPath)
	sec.LLM.APIKey = "k"
	if err := secret.Save(secretsPath, sec); err != nil {
		t.Fatal(err)
	}

	llmSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_ = json.NewEncoder(w).Encode(map[string]any{
			"choices": []any{map[string]any{
				"message": map[string]string{"content": `{"salutation":"Sehr geehrte Damen und Herren,","paragraphs":["Absatz eins.","Absatz zwei."],"closing":"Mit freundlichen Grüßen"}`},
			}},
		})
	}))
	defer llmSrv.Close()
	_ = st.SetSetting(ctx, "llm_base_url", llmSrv.URL)
	_ = st.SetSetting(ctx, "llm_model", "test")

	if err := st.SaveSender(ctx, store.SenderIdentity{
		Name: "Max", Street: "Weg 1", Zip: "32423", City: "Minden", Email: "max@example.com", Place: "Minden",
	}); err != nil {
		t.Fatal(err)
	}

	cvPath := filepath.Join(dir, "cv.pdf")
	if err := os.WriteFile(cvPath, []byte("%PDF-1.7\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	cvID, err := st.CreateCV(ctx, "CV", cvPath, "sha", "2026-01-01T00:00:00Z")
	if err != nil {
		t.Fatal(err)
	}
	if err := st.SetActiveCV(ctx, cvID); err != nil {
		t.Fatal(err)
	}

	jobID, err := st.InsertJob(ctx, store.Job{
		PortalID: "arbeitsagentur", ExternalID: "j1", Title: "Admin", Company: "Firma",
		Location: "Minden", Status: "ready", Channel: "email",
	})
	if err != nil {
		t.Fatal(err)
	}
	if err := st.AddContact(ctx, jobID, "email", "hr@example.com", "api", true); err != nil {
		t.Fatal(err)
	}

	profileID, err := st.CreateSearchProfile(ctx, "arbeitsagentur", "Test", `{"was":"it","wo":"minden","umkreis_km":25,"size":25,"max_pages":1}`)
	if err != nil {
		t.Fatal(err)
	}
	runID, err := st.CreateRun(ctx, "arbeitsagentur", profileID, "generate", 0, 0)
	if err != nil {
		t.Fatal(err)
	}

	a := &app.App{
		Store:       st,
		DataDir:     dir,
		SecretsPath: secretsPath,
		TokenPath:   filepath.Join(dir, "mcp.token"),
		Renderer: &document.Renderer{
			DataDir:  dir,
			FontsDir: filepath.Join(dir, "fonts"),
			Printer:  fakePrinter{},
		},
	}

	r := &Runner{Store: st, App: a, Sources: source.NewRegistry(fakeSource{})}
	if err := r.Execute(ctx, runID); err != nil {
		t.Fatal(err)
	}

	run, err := st.Run(ctx, runID)
	if err != nil {
		t.Fatal(err)
	}
	if run.Status != "stopped" {
		t.Fatalf("run status = %s", run.Status)
	}
	rows, err := st.Applications(ctx, "")
	if err != nil {
		t.Fatal(err)
	}
	if len(rows) != 1 {
		t.Fatalf("applications = %d", len(rows))
	}
	if rows[0].Status != "drafted" {
		t.Fatalf("application status = %s error=%s", rows[0].Status, rows[0].Error)
	}
	arts, err := st.Artifacts(ctx, rows[0].ID)
	if err != nil || len(arts) != 2 {
		t.Fatalf("artifacts = %v err=%v", arts, err)
	}
}
