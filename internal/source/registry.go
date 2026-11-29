package source

import (
	"fmt"
	"sort"
	"sync"
)

// Registry hält die Provider. Ein Portal ohne Eintrag existiert nicht.
type Registry struct {
	mu sync.RWMutex
	m  map[string]Provider
}

func NewRegistry(providers ...Provider) *Registry {
	r := &Registry{m: map[string]Provider{}}
	for _, p := range providers {
		if err := r.Register(p); err != nil {
			panic(err)
		}
	}
	return r
}

func (r *Registry) Register(p Provider) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	id := p.ID()
	if id == "" {
		return fmt.Errorf("source: provider ohne ID")
	}
	if p.Info().ID != id {
		return fmt.Errorf("source: Info().ID %q passt nicht zu ID() %q", p.Info().ID, id)
	}
	if p.Info().NeedsLogin != RequiresLogin(p) {
		return fmt.Errorf("source: %q: Info().NeedsLogin passt nicht zur Login-Schnittstelle", id)
	}
	if _, dup := r.m[id]; dup {
		return fmt.Errorf("source: %q doppelt registriert", id)
	}
	r.m[id] = p
	return nil
}

func (r *Registry) Get(id string) (Provider, error) {
	if r == nil {
		return nil, ErrUnknownPortal
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	p, ok := r.m[id]
	if !ok {
		return nil, fmt.Errorf("%w: %q", ErrUnknownPortal, id)
	}
	return p, nil
}

// List liefert die Provider nach ID sortiert.
func (r *Registry) List() []Provider {
	if r == nil {
		return nil
	}
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]Provider, 0, len(r.m))
	for _, p := range r.m {
		out = append(out, p)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID() < out[j].ID() })
	return out
}

func (r *Registry) Infos() []Info {
	list := r.List()
	out := make([]Info, 0, len(list))
	for _, p := range list {
		out = append(out, p.Info())
	}
	return out
}

func (r *Registry) Has(id string) bool {
	_, err := r.Get(id)
	return err == nil
}
