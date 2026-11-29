package queue

import (
	"archive/zip"
	"context"
	"encoding/csv"
	"path/filepath"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// TestExportSentColumnFromSend: die Spalte „gesendet“ kommt aus dem echten
// Versandpfad (SendOnce → MarkSent, SMTP gemockt), nicht aus einem Platzhalter.
func TestExportSentColumnFromSend(t *testing.T) {
	ctx := context.Background()
	st, acc, appID, secretPath := setup(t, 10)
	sentAt := time.Date(2026, 11, 29, 13, 4, 5, 0, time.UTC)
	s := New(st, secretPath, func(store.Account, string) mail.Sender {
		return &fakeSender{started: make(chan struct{})}
	})
	s.Now = func() time.Time { return sentAt }
	s.Jitter = func() time.Duration { return 0 }
	if sent, err := s.SendOnce(ctx, acc.ID); err != nil || !sent {
		t.Fatalf("send = %v, %v", sent, err)
	}

	// Eine zweite, nie gesendete Bewerbung mit Formel im Titel.
	jobID, _ := st.InsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "j2", Title: "=HYPERLINK(\"http://x\")", Company: "@Firma", Status: "ready", Channel: "email"})
	draftID, err := st.CreateApplication(ctx, store.Application{JobID: jobID, Channel: "email", Status: "drafted", ToEmail: "b@example.com", Subject: "x"})
	if err != nil {
		t.Fatal(err)
	}

	a := &app.App{Store: st, DataDir: filepath.Dir(secretPath)}
	path, err := a.Export(ctx, []int64{appID, draftID})
	if err != nil {
		t.Fatal(err)
	}
	zr, err := zip.OpenReader(path)
	if err != nil {
		t.Fatal(err)
	}
	defer zr.Close()
	var rows [][]string
	for _, f := range zr.File {
		if f.Name != "applications.csv" {
			continue
		}
		rc, _ := f.Open()
		rows, err = csv.NewReader(rc).ReadAll()
		rc.Close()
		if err != nil {
			t.Fatal(err)
		}
	}
	if len(rows) != 3 || rows[0][6] != "gesendet" {
		t.Fatalf("rows = %v", rows)
	}
	if rows[1][4] != "sent" || rows[1][6] != "2026-11-29T14:04:05+01:00" {
		t.Fatalf("sent row = %v", rows[1])
	}
	if rows[2][6] != "" {
		t.Fatalf("draft has gesendet = %q", rows[2][6])
	}
	if rows[2][1] != `'=HYPERLINK("http://x")` || rows[2][2] != "'@Firma" {
		t.Fatalf("formula not neutralised: %v", rows[2])
	}
}
