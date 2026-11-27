package store

import (
	"context"
	"errors"
	"path/filepath"
	"testing"
	"time"
)

func openTest(t *testing.T) (*Store, context.Context) {
	t.Helper()
	ctx := context.Background()
	s, err := Open(ctx, filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.Close() })
	return s, ctx
}

func TestSeed(t *testing.T) {
	s, ctx := openTest(t)

	n, err := s.Count(ctx, "portals")
	if err != nil {
		t.Fatal(err)
	}
	if n != 1 {
		t.Fatalf("portals = %d", n)
	}
	if v, ok, err := s.Setting(ctx, "dedup_days"); err != nil || !ok || v != "90" {
		t.Fatalf("dedup_days = %q ok=%t err=%v", v, ok, err)
	}
	if v, ok, _ := s.Setting(ctx, "agent_may_send"); !ok || v != "0" {
		t.Fatalf("agent_may_send = %q", v)
	}
}

func TestTransitionWritesEvent(t *testing.T) {
	s, ctx := openTest(t)

	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO jobs (portal_id, external_id, status, created_at, updated_at)
		 VALUES ('arbeitsagentur', 'x-1', 'found', ?, ?)`, now, now)
	if err != nil {
		t.Fatal(err)
	}
	id, _ := res.LastInsertId()

	if err := s.Transition(ctx, "job", id, "found", "enriched", "detail", "daemon", ""); err != nil {
		t.Fatal(err)
	}
	if err := s.Transition(ctx, "job", id, "found", "ready", "", "user", ""); !errors.Is(err, ErrConflict) {
		t.Fatalf("expected conflict, got %v", err)
	}
	events, err := s.Events(ctx, "job", id)
	if err != nil {
		t.Fatal(err)
	}
	if len(events) != 1 || events[0].ToStatus != "enriched" || events[0].Actor != "daemon" {
		t.Fatalf("events = %+v", events)
	}
}

func TestOneActiveRun(t *testing.T) {
	s, ctx := openTest(t)
	now := time.Now().UTC().Format(time.RFC3339)
	if _, err := s.db.ExecContext(ctx,
		`INSERT INTO search_profiles (portal_id, name, query_json, created_at, updated_at)
		 VALUES ('arbeitsagentur', 'p', '{}', ?, ?)`, now, now); err != nil {
		t.Fatal(err)
	}
	if _, err := s.db.ExecContext(ctx,
		`INSERT INTO runs (portal_id, search_profile_id, mode, status, started_at)
		 VALUES ('arbeitsagentur', 1, 'search', 'running', ?)`, now); err != nil {
		t.Fatal(err)
	}
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO runs (portal_id, search_profile_id, mode, status, started_at)
		 VALUES ('arbeitsagentur', 1, 'search', 'paused', ?)`, now)
	if err == nil {
		t.Fatal("second active run was allowed")
	}
}

func TestOneApplicationContact(t *testing.T) {
	s, ctx := openTest(t)
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO jobs (portal_id, external_id, status, created_at, updated_at)
		 VALUES ('arbeitsagentur', 'x-2', 'found', ?, ?)`, now, now)
	if err != nil {
		t.Fatal(err)
	}
	id, _ := res.LastInsertId()
	insert := func(v string) error {
		_, err := s.db.ExecContext(ctx,
			`INSERT INTO contacts (job_id, kind, value, source, is_application)
			 VALUES (?, 'email', ?, 'api', 1)`, id, v)
		return err
	}
	if err := insert("a@example.com"); err != nil {
		t.Fatal(err)
	}
	if err := insert("b@example.com"); err == nil {
		t.Fatal("second application contact was allowed")
	}
}
