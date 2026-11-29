package source

import "testing"

func TestApplicationByMail(t *testing.T) {
	cases := []struct {
		name string
		text string
		want MailIntent
	}{
		// leer / ohne Aussage
		{"leer", "", MailNone},
		{"kein Mailbezug", "Wir freuen uns auf Ihre Bewerbung.", MailNone},
		{"nur Post erwähnt", "Bewerbungen per Post werden nicht zurückgesandt.", MailNone},
		{"Rückfragen per Mail", "Rückfragen gerne per E-Mail an info@firma.example.", MailNone},
		{"questions by email", "For questions please email hr@firma.example.", MailNone},

		// deutsch positiv
		{"de per E-Mail", "Bitte senden Sie Ihre Bewerbung per E-Mail an bewerbung@firma.example.", MailYes},
		{"de Email ohne Bindestrich", "Bewerbungen bitte per Email.", MailYes},
		{"de elektronisch", "Wir bitten um elektronische Bewerbung.", MailYes},
		{"de ausschließlich per Mail", "Bewerbungen ausschließlich per E-Mail.", MailYes},
		{"de bevorzugt per Mail", "Bewerbungen bevorzugt per Mail an jobs@firma.example.", MailYes},
		{"de Mailadresse", "Ihre Unterlagen an folgende Mailadresse: personal@firma.example", MailYes},
		{"de sondern per Mail", "Bitte nicht per Post, sondern per E-Mail bewerben.", MailYes},
		{"de Komma andere Verneinung Post", "Ihre Bewerbung senden Sie bitte per E-Mail, nicht per Post.", MailYes},
		{"de Komma keine Anrufe", "Bewerbungen per E-Mail, bitte keine Anrufe.", MailYes},
		{"de Verneinung anderer Satz", "Bewerbung per E-Mail. Bewerbungen per Post werden nicht berücksichtigt.", MailYes},
		{"de Verneinung anderer Satz Unterlagen", "Bewerbungen gern per E-Mail. Unterlagen senden wir nicht zurück.", MailYes},
		{"de Abkürzung z. B.", "Bewerbung z. B. per E-Mail an jobs@firma.example.", MailYes},

		// englisch positiv
		{"en by email", "Please send your application by email to jobs@company.example.", MailYes},
		{"en apply via e-mail", "Apply via e-mail with your CV.", MailYes},
		{"en only by email", "Applications only by email.", MailYes},
		{"en not by post but email", "Not by post but by email, please.", MailYes},
		{"en other sentence negation", "Send your CV by email. We do not accept walk-ins.", MailYes},

		// deutsch negativ
		{"de keine Bewerbung per E-Mail", "Keine Bewerbung per E-Mail.", MailNo},
		{"de nicht per Mail", "Bitte bewerben Sie sich nicht per Mail.", MailNo},
		{"de werden nicht berücksichtigt", "Bewerbungen per E-Mail werden nicht berücksichtigt.", MailNo},
		{"de Relativsatz", "Bewerbungen, die per E-Mail eingehen, werden nicht berücksichtigt.", MailNo},
		{"de können nicht annehmen", "Bewerbungen per E-Mail können wir leider nicht annehmen.", MailNo},
		{"de ausschließlich postalisch", "Bewerbungen ausschließlich postalisch.", MailNo},
		{"de nur über das Portal", "Bewerbungen nur über unser Online-Portal.", MailNo},
		{"de Portal und Fragen per Mail", "Bewerbungen ausschließlich über unser Portal. Fragen per E-Mail an info@firma.example.", MailNo},
		{"de nicht per Mail sondern Portal", "Bitte nicht per E-Mail, sondern über das Karriereportal bewerben.", MailNo},
		{"de unerwünscht", "E-Mail-Bewerbungen sind unerwünscht.", MailNo},
		{"de ausgeschlossen", "Eine Bewerbung per E-Mail ist ausgeschlossen.", MailNo},
		{"de kein Mailversand", "Senden Sie uns Ihre Unterlagen bitte nicht elektronisch.", MailNo},

		// englisch negativ
		{"en no applications by email", "No applications by email.", MailNo},
		{"en please do not email", "Please do not email your application; apply online.", MailNo},
		{"en don't email", "Don't email us your CV.", MailNo},
		{"en will not be considered", "Applications sent by email will not be considered.", MailNo},
		{"en cannot accept", "We cannot accept applications via e-mail.", MailNo},
		{"en only online", "Applications are accepted only through our online portal.", MailNo},
		{"en only by post", "Applications only by post.", MailNo},
		{"en ignored", "Emailed applications will be ignored.", MailNo},

		// widersprüchlich → im Zweifel kein Kontakt
		{"de widersprüchlich", "Bewerbungen per E-Mail an jobs@firma.example. Keine Bewerbungen per E-Mail.", MailUnclear},
		{"de Portal und Mail ja", "Bewerbungen ausschließlich über das Portal. Bewerbung per E-Mail an jobs@firma.example.", MailUnclear},
		{"en contradictory", "Apply by email. Please do not email applications.", MailUnclear},
		{"gemischt zweisprachig", "Bewerbung per E-Mail. No applications by email.", MailUnclear},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if got := ApplicationByMail(c.text); got != c.want {
				t.Errorf("ApplicationByMail(%q) = %v, want %v", c.text, got, c.want)
			}
		})
	}
}
