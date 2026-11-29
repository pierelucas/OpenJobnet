package store

import (
	"context"
	"path/filepath"
	"strconv"
	"testing"
)

func newProfile(t *testing.T, s *Store, ctx context.Context, name string) int64 {
	t.Helper()
	id, err := s.CreateBrowserProfile(ctx, BrowserProfile{Name: name, Locale: "de-DE", Timezone: "Europe/Berlin"},
		func(id int64) string { return filepath.Join(t.TempDir(), strconv.FormatInt(id, 10)) })
	if err != nil {
		t.Fatal(err)
	}
	return id
}

func countEvents(t *testing.T, s *Store, ctx context.Context, entity string) int {
	t.Helper()
	var n int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM events WHERE entity=?`, entity).Scan(&n); err != nil {
		t.Fatal(err)
	}
	return n
}

func TestPortalSessionStatesAndEvents(t *testing.T) {
	s, ctx := openTest(t)
	p := newProfile(t, s, ctx, "Haupt")

	ps, err := s.PortalSession(ctx, "arbeitsagentur", p)
	if err != nil || ps.State != SessionUnknown || ps.CheckedAt != "" {
		t.Fatalf("default = %+v %v", ps, err)
	}
	if _, err := s.SetPortalSession(ctx, "arbeitsagentur", p, "weird", "", "daemon"); err == nil {
		t.Fatal("invalid state accepted")
	}
	changed, err := s.SetPortalSession(ctx, "arbeitsagentur", p, SessionLoggedIn, "handover", "user")
	if err != nil || !changed {
		t.Fatalf("set logged_in: %t %v", changed, err)
	}
	// Gleicher Zustand: nur checked_at, kein Ereignis.
	changed, err = s.SetPortalSession(ctx, "arbeitsagentur", p, SessionLoggedIn, "check", "daemon")
	if err != nil || changed {
		t.Fatalf("same state changed=%t %v", changed, err)
	}
	if _, err := s.SetPortalSession(ctx, "arbeitsagentur", p, SessionExpired, "redirect", "daemon"); err != nil {
		t.Fatal(err)
	}
	if n := countEvents(t, s, ctx, "portal_session"); n != 2 {
		t.Fatalf("events = %d, want 2", n)
	}
	ps, _ = s.PortalSession(ctx, "arbeitsagentur", p)
	if ps.State != SessionExpired || ps.Reason != "redirect" || ps.CheckedAt == "" || ps.ChangedAt == "" {
		t.Fatalf("after expire = %+v", ps)
	}
	list, err := s.PortalSessions(ctx, []string{"arbeitsagentur"})
	if err != nil || len(list) != 1 || list[0].ProfileName != "Haupt" {
		t.Fatalf("list = %+v %v", list, err)
	}
	if err := s.ResetPortalSessions(ctx, p, "user"); err != nil {
		t.Fatal(err)
	}
	if ps, _ = s.PortalSession(ctx, "arbeitsagentur", p); ps.State != SessionUnknown {
		t.Fatalf("after reset = %+v", ps)
	}
	// Profil löschen entfernt die Zeile (ON DELETE CASCADE).
	if _, err := s.DeleteBrowserProfile(ctx, p); err != nil {
		t.Fatal(err)
	}
	var n int
	_ = s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM portal_sessions`).Scan(&n)
	if n != 0 {
		t.Fatalf("rows after profile delete = %d", n)
	}
}

// Bestehende Datenbanken ohne Tabelle bekommen sie beim nächsten Öffnen.
func TestPortalSessionsMigration(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "old.db")
	s, err := Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.db.ExecContext(ctx, `DROP TABLE portal_sessions`); err != nil {
		t.Fatal(err)
	}
	s.Close()
	s, err = Open(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	if ok, err := s.hasColumn(ctx, "portal_sessions", "checked_at"); err != nil || !ok {
		t.Fatalf("migration: %t %v", ok, err)
	}
}

func TestRunsWaitingForLogin(t *testing.T) {
	s, ctx := openTest(t)
	p := newProfile(t, s, ctx, "Haupt")
	prof, _ := s.SearchProfiles(ctx)
	run, err := s.CreateRun(ctx, "arbeitsagentur", prof[0].ID, "search", 0, p)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.Transition(ctx, "run", run, "running", "needs_login", "login_expired", "daemon", ""); err != nil {
		t.Fatal(err)
	}
	ids, err := s.RunsWaitingForLogin(ctx, "arbeitsagentur", p)
	if err != nil || len(ids) != 1 || ids[0] != run {
		t.Fatalf("waiting = %v %v", ids, err)
	}
	if ids, _ := s.RunsWaitingForLogin(ctx, "arbeitsagentur", p+1); len(ids) != 0 {
		t.Fatal("other profile matched")
	}
}
