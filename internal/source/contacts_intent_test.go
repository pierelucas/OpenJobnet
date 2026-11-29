package source

import "testing"

func TestClassifyContextHonoursNegation(t *testing.T) {
	cases := []struct {
		name, email, ctx string
		keep, app        bool
	}{
		{"positiv", "personal@firma.example", "Bewerbung per E-Mail an", true, true},
		{"Postfach ohne Aussage", "bewerbung@firma.example", "Kontakt", true, true},
		{"verneint", "personal@firma.example", "Bewerbungen bitte nicht per E-Mail. Fragen an", true, false},
		{"Postfach verneint", "bewerbung@firma.example", "Keine Bewerbung per E-Mail.", true, false},
		{"en verneint", "jobs@firma.example", "Please do not email your application.", true, false},
		{"nur Portal", "bewerbung@firma.example", "Bewerbungen ausschließlich über unser Portal.", true, false},
		{"widersprüchlich", "bewerbung@firma.example", "Bewerbung per E-Mail. No applications by email.", false, false},
		{"andere Verneinung", "personal@firma.example", "Bewerbung per E-Mail, nicht per Post:", true, true},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			keep, app := ClassifyContext(c.email, c.ctx)
			if keep != c.keep || app != c.app {
				t.Fatalf("ClassifyContext(%q, %q) = %v, %v", c.email, c.ctx, keep, app)
			}
		})
	}
}

// Die Aussage des ganzen Textes gilt für alle Adressen, auch wenn die
// Verneinung in einem anderen Absatz steht als die Adresse.
func TestExtractContactsDocumentIntent(t *testing.T) {
	cases := []struct {
		name, text string
		want       map[string]bool
	}{
		{"positiv", "Ihre Bewerbung per E-Mail an:\n\nbewerbung@firma.example", map[string]bool{"bewerbung@firma.example": true}},
		{"verneint anderer Absatz", "Bewerbungen ausschließlich über unser Portal.\n\nKontakt: bewerbung@firma.example", map[string]bool{"bewerbung@firma.example": false}},
		{"en verneint", "No applications by email, please use the form.\n\nContact: jobs@firma.example", map[string]bool{"jobs@firma.example": false}},
		{"widersprüchlich", "Bewerbung per E-Mail an bewerbung@firma.example.\n\nBewerbungen per E-Mail werden nicht berücksichtigt.", map[string]bool{}},
		{"Verneinung anderer Kanal", "Bewerbung per E-Mail an bewerbung@firma.example.\n\nBewerbungen per Post werden nicht berücksichtigt.", map[string]bool{"bewerbung@firma.example": true}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got := ExtractContacts(c.text, "api")
			if len(got) != len(c.want) {
				t.Fatalf("got %+v", got)
			}
			for _, g := range got {
				if app, ok := c.want[g.Value]; !ok || app != g.IsApplication {
					t.Errorf("got %+v", g)
				}
			}
		})
	}
}

func TestGateContacts(t *testing.T) {
	in := []Contact{{Kind: "email", Value: "a@firma.example", IsApplication: true}, {Kind: "email", Value: "b@firma.example"}}
	if got := GateContacts(in, MailYes); len(got) != 2 || !got[0].IsApplication {
		t.Fatalf("yes: %+v", got)
	}
	if got := GateContacts(in, MailNone); len(got) != 2 || !got[0].IsApplication {
		t.Fatalf("none: %+v", got)
	}
	if got := GateContacts(in, MailNo); len(got) != 2 || got[0].IsApplication || got[1].IsApplication {
		t.Fatalf("no: %+v", got)
	}
	if !in[0].IsApplication {
		t.Fatal("GateContacts changed its input")
	}
	if got := GateContacts(in, MailUnclear); len(got) != 0 {
		t.Fatalf("unclear: %+v", got)
	}
}
