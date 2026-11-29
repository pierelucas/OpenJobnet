package app

import (
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/worker"
)

// hintProvider liefert das Detail-JSON selbst als Bewerbungshinweis.
type hintProvider struct{ *fakeProvider }

func (hintProvider) ApplicationHint(detailJSON string) string { return detailJSON }

// Verneint der Bewerbungshinweis im JSON den Mailweg, macht eine Adresse
// von der Detailseite die Stelle nicht zur E-Mail-Stelle; ist er
// widersprüchlich, wird die Adresse verworfen.
func TestPageContactsFollowJSONHint(t *testing.T) {
	cases := []struct {
		name, hint string
		wantEmail  string
		wantStored int
	}{
		{"ohne Aussage", "Wir freuen uns auf Sie.", "bewerbung@firma.example", 1},
		{"verneint", "Bewerbungen nicht per E-Mail, sondern ausschließlich über unser Portal.", "", 1},
		{"widersprüchlich", "Bewerbung per E-Mail. Keine Bewerbungen per E-Mail.", "", 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			e := newEnrichEnv(t)
			e.app.Sources = source.NewRegistry(hintProvider{e.prov})
			id := e.job(t, "r1", "")
			e.prov.details["r1"] = source.Detail{RawJSON: c.hint}
			e.browser.cands = []worker.PageCandidate{{Email: "bewerbung@firma.example", Context: "Informationen zur Bewerbung", Mailto: true}}
			if _, err := e.app.EnrichJob(e.ctx, id, EnrichOptions{BrowserProfileID: e.profile(t)}); err != nil {
				t.Fatal(err)
			}
			email, _ := e.st.ApplicationEmail(e.ctx, id)
			cs, _ := e.st.Contacts(e.ctx, id)
			if email != c.wantEmail || len(cs) != c.wantStored {
				t.Fatalf("email = %q, contacts = %+v", email, cs)
			}
		})
	}
}
