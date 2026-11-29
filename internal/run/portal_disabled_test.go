package run

import (
	"context"
	"errors"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

// Worker-Weg (§4.1): Ein ausgeschaltetes Portal sucht nicht, reichert nicht
// an und öffnet keinen Browser. Der Lauf pausiert mit Grund portal_disabled.
func TestDisabledPortalStartsNothingInWorker(t *testing.T) {
	ctx := context.Background()
	src := &loginSource{pageNoEmail: true}
	f := newLoginFixture(t, src)
	if err := f.a.SetPortalEnabled(ctx, "arbeitsagentur", false, "user"); err != nil {
		t.Fatal(err)
	}
	// SetPortalEnabled pausiert den laufenden Lauf.
	if run, _ := f.st.Run(ctx, f.run); run.Status != "paused" {
		t.Fatalf("run after disable = %s", run.Status)
	}
	// Ein Execute (z. B. von altem Code-Pfad) beginnt nichts.
	if err := f.st.Transition(ctx, "run", f.run, "paused", "running", "test", "user", ""); err != nil {
		t.Fatal(err)
	}
	err := f.r.Execute(ctx, f.run)
	if !errors.Is(err, app.ErrPortalDisabled) {
		t.Fatalf("execute = %v", err)
	}
	if run, _ := f.st.Run(ctx, f.run); run.Status != "paused" {
		t.Fatalf("run = %s", run.Status)
	}
	if n := src.searches.Load(); n != 0 {
		t.Fatalf("searches = %d", n)
	}

	// Stelle eines ausgeschalteten Portals: keine Anreicherung, kein Browser.
	id, _, err := f.st.UpsertJob(ctx, store.Job{PortalID: "arbeitsagentur", ExternalID: "x1", Title: "T", Status: "found"})
	if err != nil {
		t.Fatal(err)
	}
	_, err = f.a.EnrichJob(ctx, id, app.EnrichOptions{BrowserProfileID: f.bp, Actor: "agent"})
	if !errors.Is(err, app.ErrPortalDisabled) {
		t.Fatalf("enrich = %v", err)
	}
	if _, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user"); !errors.Is(err, app.ErrPortalDisabled) {
		t.Fatalf("login = %v", err)
	}
	if _, err := f.a.CheckLogin(ctx, "arbeitsagentur", f.bp, "user"); !errors.Is(err, app.ErrPortalDisabled) {
		t.Fatalf("check = %v", err)
	}
	if len(f.br.opened) != 0 {
		t.Fatalf("browser opened %d times", len(f.br.opened))
	}
	if job, _ := f.st.Job(ctx, id); job.Status != "found" {
		t.Fatalf("job = %s", job.Status)
	}

	// Wieder an: alles läuft.
	if err := f.a.SetPortalEnabled(ctx, "arbeitsagentur", true, "user"); err != nil {
		t.Fatal(err)
	}
	if err := f.st.Transition(ctx, "run", f.run, "paused", "running", "test", "user", ""); err != nil {
		t.Fatal(err)
	}
	if err := f.r.Execute(ctx, f.run); err != nil {
		t.Fatal(err)
	}
	if n := src.searches.Load(); n != 1 {
		t.Fatalf("searches after enable = %d", n)
	}
}

// Ausschalten mitten im Lauf: ein Lauf, der die Browser-Sitzung hält, gibt
// sie frei (Handover endet).
func TestDisablePortalReleasesLoginHandover(t *testing.T) {
	ctx := context.Background()
	f := newLoginFixture(t, &loginSource{})
	if _, err := f.a.StartLogin(ctx, "arbeitsagentur", f.bp, "user"); err != nil {
		t.Fatal(err)
	}
	if !f.hand.on {
		t.Fatal("no handover")
	}
	if err := f.a.SetPortalEnabled(ctx, "arbeitsagentur", false, "user"); err != nil {
		t.Fatal(err)
	}
	if _, _, ok := f.a.LoginActive(); ok || f.hand.on {
		t.Fatalf("login still active (handover=%t)", f.hand.on)
	}
}
