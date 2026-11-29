package source

import "testing"

func TestExtractContacts(t *testing.T) {
	cases := []struct {
		name string
		text string
		app  string
		all  []string
	}{
		{"bewerbung im absatz", "Wir freuen uns.\n\nBitte senden Sie Ihre Bewerbung an hr@firma.example.", "hr@firma.example", []string{"hr@firma.example"}},
		{"lead-in mit doppelpunkt", "Ihre Unterlagen bitte an:\n\n[jana@firma.example](mailto:jana@firma.example)", "jana@firma.example", []string{"jana@firma.example"}},
		{"bewerbungspostfach", "Kontakt\n\nbewerbung@firma.example", "bewerbung@firma.example", []string{"bewerbung@firma.example"}},
		{"nur fragen", "Bewirb dich über unser Bewerbungsformular.\n\nBei Fragen: info@firma.example", "", []string{"info@firma.example"}},
		{"ansprechperson", "**Ansprechperson:**\nErika Mustermann\nerika@firma.example", "", []string{"erika@firma.example"}},
		{"datenschutz verworfen", "Hinweise zum Datenschutz: dsb@firma.example", "", nil},
		{"noreply verworfen", "Bewerbung an noreply@firma.example", "", nil},
		{"online-bewerbung ist kein mailbezug", "Nutzen Sie die Online-Bewerbung.\nKontakt: team@firma.example", "", []string{"team@firma.example"}},
		{"nur eine bewerbungsadresse", "Bewerbung an a@firma.example oder b@firma.example", "a@firma.example", []string{"a@firma.example", "b@firma.example"}},
		{"dubletten und gross", "Bewerbung: HR@Firma.example [hr@firma.example](mailto:hr@firma.example).", "hr@firma.example", []string{"hr@firma.example"}},
		{"kein text", "", "", nil},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got := ExtractContacts(c.text, "api")
			app := ""
			var all []string
			for _, g := range got {
				all = append(all, g.Value)
				if g.IsApplication {
					if app != "" {
						t.Fatal("two application contacts")
					}
					app = g.Value
				}
			}
			if app != c.app {
				t.Fatalf("app = %q want %q (%+v)", app, c.app, got)
			}
			if len(all) != len(c.all) {
				t.Fatalf("all = %v want %v", all, c.all)
			}
			for i := range all {
				if all[i] != c.all[i] {
					t.Fatalf("all = %v want %v", all, c.all)
				}
			}
		})
	}
}

func TestContactsFromCandidatesRejectsGarbage(t *testing.T) {
	got := ContactsFromCandidates([]PageCandidate{
		{Email: "not an email", Context: "Bewerbung"},
		{Email: "x@y.example <script>", Context: "Bewerbung"},
		{Email: "jobs@firma.example", Context: ""},
	}, "page")
	if len(got) != 1 || got[0].Value != "jobs@firma.example" || !got[0].IsApplication || got[0].Source != "page" {
		t.Fatalf("got %+v", got)
	}
}
