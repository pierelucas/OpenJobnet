package source

import (
	"context"
	"errors"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

var ErrNeedsHuman = errors.New("needs human")

type Query struct {
	Was       string
	Wo        string
	UmkreisKM int
	Size      int
	MaxPages  int
}

type Listing struct {
	ExternalID  string
	Title       string
	Company     string
	Location    string
	URL         string
	ExternalURL string
	RawJSON     string
}

type Detail struct {
	Title       string
	Company     string
	Location    string
	URL         string
	ExternalURL string
	RawJSON     string
	Email       string
}

type Source interface {
	ID() string
	Search(ctx context.Context, q Query, page int) ([]Listing, bool, error)
	Enrich(ctx context.Context, job store.Job) (Detail, error)
}
