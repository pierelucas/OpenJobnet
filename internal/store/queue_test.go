package store

import (
	"context"
	"errors"
	"path/filepath"
	"testing"
	"time"
)

func createAccount(t *testing.T, s *Store, cap int) int64 {
	t.Helper()
	id, err := s.CreateAccount(context.Background(), Account{
		Label: "Test", Host: "127.0.0.1", Port: 2525, Username: "u",
		FromAddress: "ich@example.com", MailboxType: "own_domain",
		DailyCap: cap, MinIntervalSeconds: 20,
	})
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func createJobAndDraft(t *testing.T, s *Store, externalID, to string) (int64, int64) {
	t.Helper()
	ctx := context.Background()
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO jobs (portal_id, external_id, title, company, status, channel, created_at, updated_at)
		 VALUES ('arbeitsagentur', ?, 'Titel', 'Firma', 'ready', 'email', ?, ?)`, externalID, now, now)
	if err != nil {
		t.Fatal(err)
	}
	jobID, _ := res.LastInsertId()
	if _, err := s.db.ExecContext(ctx,
		`INSERT INTO contacts (job_id, kind, value, source, is_application) VALUES (?, 'email', ?, 'api', 1)`,
		jobID, to); err != nil {
		t.Fatal(err)
	}
	res, err = s.db.ExecContext(ctx,
		`INSERT INTO applications (job_id, attempt, channel, status, to_email, subject, body_text, created_at, updated_at)
		 VALUES (?, 1, 'email', 'drafted', ?, 'Betreff', 'Text', ?, ?)`, jobID, to, now, now)
	if err != nil {
		t.Fatal(err)
	}
	appID, _ := res.LastInsertId()

	dir := t.TempDir()
	for _, kind := range []string{"anschreiben_pdf", "lebenslauf_pdf"} {
		path := filepath.Join(dir, kind+".pdf")
		if _, err := s.db.ExecContext(ctx,
			`INSERT INTO artifacts (application_id, kind, path, bytes, sha256) VALUES (?, ?, ?, 3, 'abc')`,
			appID, kind, path); err != nil {
			t.Fatal(err)
		}
	}
	return jobID, appID
}

func TestEnqueueClaimLimitAndDedup(t *testing.T) {
	s, ctx := openTest(t)
	accountID := createAccount(t, s, 1)
	jobID, _ := createJobAndDraft(t, s, "job-1", "hr@example.com")

	appID, err := s.EnqueueJob(ctx, jobID, accountID, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if appID == 0 {
		t.Fatal("no application")
	}

	claim, err := s.ClaimNext(ctx, accountID, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if claim.MessageID == "" || claim.To != "hr@example.com" {
		t.Fatalf("claim = %+v", claim)
	}
	if len(claim.Artifacts) != 2 {
		t.Fatalf("artifacts = %d", len(claim.Artifacts))
	}

	if err := s.MarkSent(ctx, claim.ApplicationID, claim.MessageID, claim.MessageID, time.Now()); err != nil {
		t.Fatal(err)
	}
	if err := s.InsertDedupForApplication(ctx, claim.ApplicationID, time.Now()); err != nil {
		t.Fatal(err)
	}
	n, err := s.CountSentToday(ctx, accountID, time.Now())
	if err != nil || n != 1 {
		t.Fatalf("sent today = %d err=%v", n, err)
	}
	hit, err := s.DedupHit(ctx, "arbeitsagentur", "job-1", "hr@example.com", 90, time.Now())
	if err != nil || !hit {
		t.Fatalf("dedup hit=%t err=%v", hit, err)
	}

	// Ein zweiter Lauf auf dieselbe Stelle wird von der Sperre abgewiesen.
	if _, err := s.EnqueueJob(ctx, jobID, accountID, time.Now()); !errors.Is(err, ErrConflict) {
		t.Fatalf("expected dedup conflict, got %v", err)
	}

	// Limit erreicht: keine weitere Queue-Zeile wird beansprucht.
	if _, err := s.ClaimNext(ctx, accountID, time.Now()); !errors.Is(err, ErrLimit) {
		t.Fatalf("expected limit, got %v", err)
	}
}

func TestRecoverMarksSendingUncertain(t *testing.T) {
	s, ctx := openTest(t)
	accountID := createAccount(t, s, 10)
	jobID, _ := createJobAndDraft(t, s, "job-2", "hr@example.com")
	if _, err := s.EnqueueJob(ctx, jobID, accountID, time.Now()); err != nil {
		t.Fatal(err)
	}
	claim, err := s.ClaimNext(ctx, accountID, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Recover(ctx, time.Now()); err != nil {
		t.Fatal(err)
	}
	var status string
	if err := s.db.QueryRowContext(ctx, `SELECT status FROM applications WHERE id=?`, claim.ApplicationID).Scan(&status); err != nil {
		t.Fatal(err)
	}
	if status != "uncertain" {
		t.Fatalf("status = %s", status)
	}
	hit, _ := s.DedupHit(ctx, "arbeitsagentur", "job-2", "hr@example.com", 90, time.Now())
	if !hit {
		t.Fatal("uncertain must count as dedup")
	}
}
