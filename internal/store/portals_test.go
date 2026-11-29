package store

import (
	"context"
	"path/filepath"
	"testing"
)

func TestPortalEnabledDefaultsAndToggle(t *testing.T) {
	ctx := context.Background()
	s, err := Open(ctx, filepath.Join(t.TempDir(), "db.sqlite"))
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	// Neue Portale aus dem Code-Register sind an (Juelz 29.11.2026: Mühlenkreis an).
	if err := s.SyncPortals(ctx, []PortalInfo{{ID: "arbeitsagentur", Name: "Arbeitsagentur", CanSearch: true}, {ID: "muehlenkreis", Name: "Arbeit im Mühlenkreis", CanSearch: true}}); err != nil {
		t.Fatal(err)
	}
	for _, id := range []string{"arbeitsagentur", "muehlenkreis"} {
		if on, err := s.PortalEnabled(ctx, id); err != nil || !on {
			t.Fatalf("%s enabled = %v, %v", id, on, err)
		}
	}
	if on, _ := s.PortalEnabled(ctx, "nope"); on {
		t.Fatal("unbekanntes Portal gilt als an")
	}
	changed, err := s.SetPortalEnabled(ctx, "muehlenkreis", false, "user")
	if err != nil || !changed {
		t.Fatalf("disable = %v, %v", changed, err)
	}
	if changed, _ := s.SetPortalEnabled(ctx, "muehlenkreis", false, "user"); changed {
		t.Fatal("zweites Ausschalten meldet Wechsel")
	}
	// Ein Neustart (SyncPortals) schaltet nicht wieder ein.
	if err := s.SyncPortals(ctx, []PortalInfo{{ID: "muehlenkreis", Name: "Arbeit im Mühlenkreis", CanSearch: true}}); err != nil {
		t.Fatal(err)
	}
	if on, _ := s.PortalEnabled(ctx, "muehlenkreis"); on {
		t.Fatal("SyncPortals hat das Portal wieder eingeschaltet")
	}
	var n int
	if err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM events WHERE entity='portal' AND from_status='enabled' AND to_status='disabled' AND reason='muehlenkreis' AND actor='user'`).Scan(&n); err != nil || n != 1 {
		t.Fatalf("events = %d, %v", n, err)
	}
	if _, err := s.SetPortalEnabled(ctx, "nope", true, "user"); err != ErrNotFound {
		t.Fatalf("unknown = %v", err)
	}
	if _, err := s.SetPortalEnabled(ctx, "muehlenkreis", true, "hacker"); err == nil {
		t.Fatal("actor nicht geprüft")
	}
}
