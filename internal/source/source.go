// Package source beschreibt die Anbindung an Jobportale. Jedes Portal ist ein
// Provider: Suche, Detail-Anreicherung und Kontakt-Extraktion. Der Daemon
// kennt Portale nur über die Registry, nie über ein konkretes Paket.
package source

import (
	"context"
	"errors"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

// ErrNeedsHuman heißt: Login-Wand oder Sicherheitsabfrage. Der Adapter
// versucht nichts weiter.
var ErrNeedsHuman = errors.New("needs human")

// ErrUnknownPortal heißt: kein Adapter für diese portal_id registriert.
var ErrUnknownPortal = errors.New("unknown portal")

// Info sind die Registerdaten eines Portals, wie sie in `portals` stehen.
type Info struct {
	ID         string
	Name       string
	CanSearch  bool
	CanEmail   bool
	NeedsLogin bool
}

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

// Contact ist eine extrahierte Tatsache. Kein Provider konstruiert Adressen.
type Contact struct {
	Kind          string // email
	Value         string
	Source        string // api oder page
	IsApplication bool
}

// Detail ist das Ergebnis der JSON-Anreicherung.
type Detail struct {
	Title       string
	Company     string
	Location    string
	URL         string
	ExternalURL string
	RawJSON     string
	Contacts    []Contact
}

// ApplicationEmail liefert die als Bewerbungskontakt markierte Adresse.
func (d Detail) ApplicationEmail() string {
	for _, c := range d.Contacts {
		if c.Kind == "email" && c.IsApplication {
			return c.Value
		}
	}
	return ""
}

// PageCandidate ist, was der Worker auf einer Detailseite findet: eine
// Adresse und der kurze sichtbare Text davor. Kein Seiteninhalt darüber hinaus.
type PageCandidate struct {
	Email   string `json:"email"`
	Context string `json:"context"`
	Mailto  bool   `json:"mailto"`
}

// Source ist die Schnittstelle aus ARCHITECTURE §6.
type Source interface {
	ID() string
	Search(ctx context.Context, q Query, page int) (listings []Listing, done bool, err error)
	Enrich(ctx context.Context, job store.Job) (Detail, error)
}

// Provider erweitert Source um das, was Registry, Runner und Worker brauchen.
type Provider interface {
	Source
	Info() Info
	// ParseQuery liest das portal-spezifische query_json eines Suchprofils.
	ParseQuery(queryJSON string) (Query, error)
	// DetailPageURL ist die Seite, die der Worker öffnet, wenn das JSON keine
	// Bewerbungsadresse hat. Leer heißt: kein Browserweg.
	DetailPageURL(job store.Job) string
	// ContactsFromPage bewertet die Kandidaten des Workers nach denselben
	// Regeln wie das JSON. Nur sichtbare Bewerbungskontakte zählen.
	ContactsFromPage(cands []PageCandidate) []Contact
}
