package store

import (
	"errors"
	"strconv"
	"testing"
)

func TestBrowserProfileDeleteRules(t *testing.T) {
	s, ctx := openTest(t)
	px, err := s.CreateProxy(ctx, Proxy{Name: "P", Server: "http://p:1"})
	if err != nil {
		t.Fatal(err)
	}
	dirFor := func(id int64) string { return "/data/profiles/" + strconv.FormatInt(id, 10) }
	bp, err := s.CreateBrowserProfile(ctx, BrowserProfile{Name: "BA", Locale: "de-DE", Timezone: "Europe/Berlin", ProxyID: px}, dirFor)
	if err != nil {
		t.Fatal(err)
	}
	if p, _ := s.BrowserProfile(ctx, bp); p.Dir != dirFor(bp) || p.ProxyID != px {
		t.Fatalf("profile = %+v", p)
	}
	if err := s.DeleteProxy(ctx, px); !errors.Is(err, ErrInUse) {
		t.Fatalf("delete used proxy: %v", err)
	}
	sp, _ := s.CreateSearchProfile(ctx, "arbeitsagentur", "p", `{}`)
	run, err := s.CreateRun(ctx, "arbeitsagentur", sp, "search", 0, bp)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := s.DeleteBrowserProfile(ctx, bp); !errors.Is(err, ErrInUse) {
		t.Fatalf("delete profile of active run: %v", err)
	}
	if err := s.Transition(ctx, "run", run, "", "stopped", "stop", "user", ""); err != nil {
		t.Fatal(err)
	}
	var stoppedAt *string
	if err := s.db.QueryRowContext(ctx, `SELECT stopped_at FROM runs WHERE id = ?`, run).Scan(&stoppedAt); err != nil || stoppedAt == nil {
		t.Fatalf("stopped_at not set: %v", err)
	}
	if _, err := s.DeleteBrowserProfile(ctx, bp); err != nil {
		t.Fatalf("delete after stop: %v", err)
	}
	if r, _ := s.Run(ctx, run); r.BrowserProfileID != 0 {
		t.Fatalf("run still references profile: %+v", r)
	}
	if _, err := s.BrowserProfile(ctx, bp); !errors.Is(err, ErrNotFound) {
		t.Fatalf("profile = %v", err)
	}
	if err := s.DeleteProxy(ctx, px); err != nil {
		t.Fatal(err)
	}
}
