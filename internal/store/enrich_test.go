package store

import (
	"context"
	"database/sql"
	"errors"
	"path/filepath"
	"testing"

	_ "modernc.org/sqlite"
)

func TestSaveEnrichmentOneApplicationContact(t *testing.T) {
	s, ctx := openTest(t)
	id, err := s.InsertJob(ctx, Job{PortalID: "arbeitsagentur", ExternalID: "r1", Title: "Admin"})
	if err != nil {
		t.Fatal(err)
	}
	if err := s.SaveEnrichment(ctx, id, `{"a":1}`, "https://ats.example/1", []NewContact{
		{Kind: "email", Value: "info@firma.example", Source: "api"},
		{Kind: "email", Value: "jobs@firma.example", Source: "api", IsApplication: true},
	}); err != nil {
		t.Fatal(err)
	}
	// Zweiter Durchlauf: Dublette (anders geschrieben) und eine zweite Bewerbungsadresse.
	if err := s.SaveEnrichment(ctx, id, "", "https://other.example", []NewContact{
		{Kind: "email", Value: "JOBS@firma.example", Source: "page", IsApplication: true},
		{Kind: "email", Value: "hr@firma.example", Source: "page", IsApplication: true},
	}); err != nil {
		t.Fatal(err)
	}
	cs, err := s.Contacts(ctx, id)
	if err != nil {
		t.Fatal(err)
	}
	if len(cs) != 3 {
		t.Fatalf("contacts = %+v", cs)
	}
	apps := 0
	for _, c := range cs {
		if c.IsApplication {
			apps++
			if c.Value != "jobs@firma.example" {
				t.Fatalf("application = %q", c.Value)
			}
		}
	}
	if apps != 1 {
		t.Fatalf("application contacts = %d", apps)
	}
	j, err := s.Job(ctx, id)
	if err != nil {
		t.Fatal(err)
	}
	if j.DetailJSON != `{"a":1}` || j.ExternalURL != "https://ats.example/1" || j.EnrichedAt == "" {
		t.Fatalf("job = %+v", j)
	}
	if err := s.SaveEnrichment(ctx, 999, "", "", nil); !errors.Is(err, ErrNotFound) {
		t.Fatalf("missing job: %v", err)
	}
	if err := s.SaveEnrichment(ctx, id, "", "", []NewContact{{Kind: "email", Value: "x@y.example", Source: "guess"}}); err == nil {
		t.Fatal("unknown source accepted")
	}
}

func TestTransitionJobSetsChannelAndEvent(t *testing.T) {
	s, ctx := openTest(t)
	id, _ := s.InsertJob(ctx, Job{PortalID: "arbeitsagentur", ExternalID: "r1"})
	if err := s.TransitionJob(ctx, id, "found", "enriched", "", "detail", "daemon", ""); err != nil {
		t.Fatal(err)
	}
	if err := s.TransitionJob(ctx, id, "enriched", "ready", "email", "classify", "daemon", ""); err != nil {
		t.Fatal(err)
	}
	if err := s.TransitionJob(ctx, id, "enriched", "needs_contact", "", "x", "daemon", ""); !errors.Is(err, ErrConflict) {
		t.Fatalf("wrong from: %v", err)
	}
	j, _ := s.Job(ctx, id)
	if j.Status != "ready" || j.Channel != "email" {
		t.Fatalf("job = %+v", j)
	}
	ev, _ := s.Events(ctx, "job", id)
	if len(ev) != 2 || ev[0].ToStatus != "enriched" || ev[1].FromStatus != "enriched" {
		t.Fatalf("events = %+v", ev)
	}
}

func TestMigrationAddsColumnsToOldDatabase(t *testing.T) {
	ctx := context.Background()
	path := filepath.Join(t.TempDir(), "old.db")
	db, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatal(err)
	}
	// Tabelle jobs im Stand cd22bbc, ohne detail_json und enriched_at.
	if _, err := db.ExecContext(ctx, `CREATE TABLE jobs (
		id INTEGER PRIMARY KEY AUTOINCREMENT, portal_id TEXT NOT NULL, external_id TEXT NOT NULL,
		title TEXT, company TEXT, location TEXT, url TEXT, external_url TEXT, raw_json TEXT,
		status TEXT NOT NULL DEFAULT 'found', channel TEXT, score REAL,
		created_at TEXT NOT NULL, updated_at TEXT NOT NULL, UNIQUE (portal_id, external_id))`); err != nil {
		t.Fatal(err)
	}
	if _, err := db.ExecContext(ctx, `INSERT INTO jobs (portal_id, external_id, created_at, updated_at) VALUES ('arbeitsagentur','old','x','x')`); err != nil {
		t.Fatal(err)
	}
	db.Close()
	for i := 0; i < 2; i++ { // zweimal öffnen: idempotent
		s, err := Open(ctx, path)
		if err != nil {
			t.Fatal(err)
		}
		j, err := s.Job(ctx, 1)
		if err != nil || j.ExternalID != "old" || j.DetailJSON != "" {
			t.Fatalf("job = %+v, %v", j, err)
		}
		s.Close()
	}
}

func TestSyncPortalsKeepsEnabled(t *testing.T) {
	s, ctx := openTest(t)
	if _, err := s.db.ExecContext(ctx, `UPDATE portals SET enabled=0 WHERE id='arbeitsagentur'`); err != nil {
		t.Fatal(err)
	}
	if err := s.SyncPortals(ctx, []PortalInfo{{ID: "arbeitsagentur", Name: "BA", CanSearch: true}}); err != nil {
		t.Fatal(err)
	}
	list, _ := s.PortalList(ctx)
	if len(list) != 1 || list[0]["name"] != "BA" || list[0]["enabled"] != false || list[0]["can_email"] != false {
		t.Fatalf("list = %+v", list)
	}
}

func TestJobsByStatus(t *testing.T) {
	s, ctx := openTest(t)
	a, _ := s.InsertJob(ctx, Job{PortalID: "arbeitsagentur", ExternalID: "a"})
	_, _ = s.InsertJob(ctx, Job{PortalID: "arbeitsagentur", ExternalID: "b", Status: "ready"})
	list, err := s.JobsByStatus(ctx, "arbeitsagentur", "found", 10)
	if err != nil || len(list) != 1 || list[0].ID != a {
		t.Fatalf("list = %+v, %v", list, err)
	}
}
