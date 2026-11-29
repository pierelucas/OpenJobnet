package source

import (
	"context"
	"errors"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

type stubProvider struct{ id string }

func (s stubProvider) ID() string { return s.id }
func (s stubProvider) Info() Info { return Info{ID: s.id, Name: s.id} }
func (s stubProvider) ParseQuery(string) (Query, error) {
	return Query{}, nil
}
func (s stubProvider) Search(context.Context, Query, int) ([]Listing, bool, error) {
	return nil, true, nil
}
func (s stubProvider) Enrich(context.Context, store.Job) (Detail, error) { return Detail{}, nil }
func (s stubProvider) DetailPage(store.Job) PageSpec                     { return PageSpec{} }
func (s stubProvider) ContactsFromPage([]PageCandidate) []Contact        { return nil }

func TestRegistry(t *testing.T) {
	r := NewRegistry(stubProvider{"b"}, stubProvider{"a"})
	if p, err := r.Get("a"); err != nil || p.ID() != "a" {
		t.Fatalf("get a: %v", err)
	}
	if _, err := r.Get("x"); !errors.Is(err, ErrUnknownPortal) {
		t.Fatalf("unknown: %v", err)
	}
	if err := r.Register(stubProvider{"a"}); err == nil {
		t.Fatal("duplicate accepted")
	}
	infos := r.Infos()
	if len(infos) != 2 || infos[0].ID != "a" || infos[1].ID != "b" {
		t.Fatalf("infos = %+v", infos)
	}
	var nilReg *Registry
	if _, err := nilReg.Get("a"); !errors.Is(err, ErrUnknownPortal) {
		t.Fatal("nil registry")
	}
}
