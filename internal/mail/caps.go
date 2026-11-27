package mail

// Caps sind die Vorschläge der UI. Der Nutzer darf den Wert ändern; die
// Tabelle ist keine harte Grenze.
type Cap struct {
	Type    string
	Cap     int
	Warning string
}

var Caps = []Cap{
	{"gmail", 30, "Hartes Limit liegt bei etwa 500. Viele verschiedene Empfänger mit Anhang sperren früher."},
	{"google_workspace", 50, "Hartes Limit liegt bei etwa 2000. Dieselbe Warnung."},
	{"gmx", 15, "Sperren deutlich früher als bei Gmail."},
	{"mailbox_org", 30, "Privatpostfach, kein Massenkanal."},
	{"own_domain", 30, "Nur sinnvoll mit SPF, DKIM und DMARC. Höher erst nach Tagen ohne Bounces."},
}

func Suggest(mailboxType string) (Cap, bool) {
	for _, c := range Caps {
		if c.Type == mailboxType {
			return c, true
		}
	}
	return Cap{}, false
}
