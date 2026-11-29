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
	ID        string
	Name      string
	CanSearch bool
	CanEmail  bool
	// NeedsLogin heißt: das Portal braucht eine Anmeldung im Browser-Profil
	// (Provider implementiert LoginProvider). Ein Captcha vor Kontaktdaten
	// ist kein Login.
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
	// BARefnr ist die Referenznummer der Bundesagentur, wenn die Stelle eine
	// BA-Stelle ist. EURESID ist die EURES-ID, wenn der Provider sie kennt.
	// Beide steuern den EURES-Kontaktweg (§6.4); sie werden nicht gespeichert.
	BARefnr string
	EURESID string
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

// PageSpec sagt dem Worker, welche Seite er öffnet, welchen Cookie-Hinweis
// er ablehnen darf (§9.2) und in welchem Block Kontakte stehen.
type PageSpec struct {
	URL string
	// ConsentRejectSelector ist der Knopf, der nur notwendige Cookies lässt.
	ConsentRejectSelector string
	// ContactSelector begrenzt die Suche nach Adressen auf den Kontaktblock.
	ContactSelector string
	// ContactHeading wird jedem Kandidaten aus dem Block als Kontext
	// vorangestellt, z. B. „Informationen zur Bewerbung“.
	ContactHeading string
}

// ApplicationHinter ist optional: eine Quelle, deren Detail-JSON einen
// Bewerbungshinweis trägt (BA: die Stellenbeschreibung). Die App wendet
// dessen Aussage (ApplicationByMail, GateContacts) auch auf Kontakte aus dem
// EURES- und dem Browserweg an. So hebt eine Adresse von der Detailseite
// ein „keine Bewerbung per E-Mail“ im JSON nicht auf.
type ApplicationHinter interface {
	ApplicationHint(detailJSON string) string
}

// HintIntent liest die Aussage des Bewerbungshinweises einer Quelle.
// Quellen ohne ApplicationHinter oder ohne Detail-JSON: MailNone.
func HintIntent(src any, detailJSON string) MailIntent {
	h, ok := src.(ApplicationHinter)
	if !ok || detailJSON == "" {
		return MailNone
	}
	return ApplicationByMail(h.ApplicationHint(detailJSON))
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
	// DetailPage beschreibt die Seite, die der Worker öffnet, wenn das JSON
	// keine Bewerbungsadresse hat. Leere URL heißt: kein Browserweg.
	DetailPage(job store.Job) PageSpec
	// ContactsFromPage bewertet die Kandidaten des Workers nach denselben
	// Regeln wie das JSON. Nur sichtbare Bewerbungskontakte zählen.
	ContactsFromPage(cands []PageCandidate) []Contact
}
