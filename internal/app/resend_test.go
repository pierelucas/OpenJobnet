package app

import (
	"context"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

func TestResendCopiesArtifactsAndBypassesDedup(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	accID, err := st.CreateAccount(ctx, store.Account{
		Label: "Test", Host: "127.0.0.1", Port: 2525, Username: "u",
		FromAddress: "ich@example.com", MailboxType: "own_domain",
		DailyCap: 30, MinIntervalSeconds: 45,
	})
	if err != nil {
		t.Fatal(err)
	}
	jobID, err := st.InsertJob(ctx, store.Job{
		PortalID: "arbeitsagentur", ExternalID: "j1", Title: "Titel", Company: "Firma",
		Status: "ready", Channel: "email",
	})
	if err != nil {
		t.Fatal(err)
	}
	appID, err := st.CreateApplication(ctx, store.Application{
		JobID: jobID, Channel: "email", Status: "sent", ToEmail: "hr@example.com",
		Subject: "Betreff", BodyText: "Text", TemplateID: "din5008-a",
	})
	if err != nil {
		t.Fatal(err)
	}
	for _, kind := range []string{"anschreiben_pdf", "lebenslauf_pdf"} {
		p := filepath.Join(dir, kind+".pdf")
		if err := os.WriteFile(p, []byte("%PDF-1.7\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := st.AddArtifact(ctx, appID, kind, p, 8, "sha"); err != nil {
			t.Fatal(err)
		}
	}
	if err := st.InsertDedupForApplication(ctx, appID, time.Now()); err != nil {
		t.Fatal(err)
	}

	a := &App{Store: st, DataDir: dir}
	newID, err := a.Resend(ctx, appID, accID)
	if err != nil {
		t.Fatal(err)
	}
	if newID == appID {
		t.Fatal("resend reused the old row")
	}
	row, err := st.Application(ctx, newID)
	if err != nil {
		t.Fatal(err)
	}
	if row.Status != "queued" || row.Attempt != 2 || !row.ManualResend {
		t.Fatalf("row = %+v", row)
	}
	arts, err := st.Artifacts(ctx, newID)
	if err != nil || len(arts) != 2 {
		t.Fatalf("artifacts = %v err=%v", arts, err)
	}
	for _, art := range arts {
		if _, err := os.Stat(art.Path); err != nil {
			t.Fatalf("missing copy %s", art.Path)
		}
	}
	hit, err := st.DedupHit(ctx, "arbeitsagentur", "j1", "hr@example.com", 90, time.Now())
	if err != nil || !hit {
		t.Fatalf("dedup hit=%t err=%v", hit, err)
	}
}

func TestMarkBouncedByMessageID(t *testing.T) {
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	jobID, err := st.InsertJob(ctx, store.Job{
		PortalID: "arbeitsagentur", ExternalID: "j2", Status: "ready", Channel: "email",
	})
	if err != nil {
		t.Fatal(err)
	}
	appID, err := st.CreateApplication(ctx, store.Application{
		JobID: jobID, Channel: "email", Status: "sent", ToEmail: "hr@example.com", Subject: "x",
	})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := st.MarkBouncedByMessageID(ctx, "<nope@example.com>", "550", time.Now()); err != nil {
		t.Fatal(err)
	}
	// Die Zeile hat keine message_id; der Test prüft den Negativfall.
	if hit, _ := st.MarkBouncedByMessageID(ctx, "<nope@example.com>", "550", time.Now()); hit {
		t.Fatal("unknown message id must not match")
	}
	_ = appID
}
