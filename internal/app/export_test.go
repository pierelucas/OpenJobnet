package app

import (
	"archive/zip"
	"context"
	"os"
	"path/filepath"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

func TestExportContainsCSVAndPDFs(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	jobID, err := st.InsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "j1", Title: "Admin", Company: "Firma", Status: "ready", Channel: "email"})
	if err != nil {
		t.Fatal(err)
	}
	appID, err := st.CreateApplication(ctx, store.Application{JobID: jobID, Channel: "email", Status: "sent", ToEmail: "hr@example.com", Subject: "x"})
	if err != nil {
		t.Fatal(err)
	}
	for _, kind := range []string{"anschreiben_pdf", "lebenslauf_pdf"} {
		p := filepath.Join(dir, kind+".pdf")
		if err := os.WriteFile(p, []byte("%PDF-1.7\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := st.AddArtifact(ctx, appID, kind, p, 8, "x"); err != nil {
			t.Fatal(err)
		}
	}

	a := &App{Store: st, DataDir: dir}
	path, err := a.Export(ctx, []int64{appID})
	if err != nil {
		t.Fatal(err)
	}
	zr, err := zip.OpenReader(path)
	if err != nil {
		t.Fatal(err)
	}
	defer zr.Close()
	names := map[string]bool{}
	for _, f := range zr.File {
		names[f.Name] = true
	}
	for _, want := range []string{"applications.csv", "1/anschreiben_pdf.pdf", "1/lebenslauf_pdf.pdf"} {
		if !names[want] {
			t.Fatalf("zip missing %q: %v", want, names)
		}
	}
}
