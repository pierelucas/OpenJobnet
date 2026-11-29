package source

import (
	"regexp"
	"strings"
)

// Regeln der Kontakt-Extraktion (ARCHITECTURE §4.4, §6.1):
//
//   - Es zählt nur, was als Adresse im Text steht. Nichts wird konstruiert.
//   - Bewerbungskontakt ist eine Adresse nur, wenn ihr Absatz (oder ein mit
//     ":" endender Absatz davor) einen Bewerbungsbezug hat oder das Postfach
//     eindeutig ein Bewerbungspostfach ist (bewerbung@, karriere@, jobs@ …).
//   - „Bewerbungsformular“, „Online-Bewerbung“ und ähnliche Wörter sind kein
//     Bewerbungsbezug für eine Mailadresse.
//   - Eine reine Rückfragen-Adresse („Bei Fragen …“, „Ansprechperson“) ist
//     ein Kontakt, aber keine Bewerbungsadresse.
//   - Datenschutz-, No-Reply- und Technik-Postfächer werden verworfen.
//   - Verneint der Kontext eine Bewerbung per E-Mail („keine Bewerbung per
//     E-Mail“, „ausschließlich über das Portal“), ist die Adresse keine
//     Bewerbungsadresse, auch nicht bewerbung@. Ist er widersprüchlich,
//     wird sie verworfen (im Zweifel kein Kontakt). Siehe ApplicationByMail.
//   - Dasselbe gilt für den ganzen Text einer Anzeige (GateContacts).

var emailRe = regexp.MustCompile(`(?i)[a-z0-9._%+\-]+@[a-z0-9\-]+(?:\.[a-z0-9\-]+)*\.[a-z]{2,24}`)

var blockSplit = regexp.MustCompile(`\n[ \t\x{00a0}]*\n`)

var strongRe = regexp.MustCompile(`(?i)bewerb|unterlagen|\bapply\b|\bapplications?\b|\bcv\b|lebenslauf`)

var privacyRe = regexp.MustCompile(`(?i)datenschutz|privacy|\bdsgvo\b|\bgdpr\b`)

// Wörter, die „bewerb…“ enthalten, aber auf ein Formular statt eine Adresse
// zeigen. Sie werden vor der Prüfung entfernt.
var formWords = regexp.MustCompile(`(?i)bewerbungs?formular\w*|bewerbungs?portal\w*|online[- ]?bewerbung\w*|bewerbermanagement\w*|bewerbungsmanagement\w*|bewerbungs?tool\w*|bewerbungs?link\w*|bewerbungs?button\w*|karriereseite\w*`)

var applicationMailbox = map[string]bool{
	"bewerbung": true, "bewerbungen": true, "bewerber": true, "jobs": true, "job": true,
	"karriere": true, "career": true, "careers": true, "recruiting": true, "recruitment": true,
	"application": true, "applications": true, "apply": true, "stellen": true, "ausbildung": true,
}

var discardMailbox = map[string]bool{
	"noreply": true, "no-reply": true, "donotreply": true, "do-not-reply": true,
	"datenschutz": true, "privacy": true, "dsb": true, "dpo": true, "abuse": true,
	"postmaster": true, "webmaster": true, "newsletter": true, "unsubscribe": true,
}

func normalizeEmail(s string) string {
	s = strings.TrimSpace(strings.ToLower(s))
	return strings.TrimRight(s, ".")
}

func localPart(email string) string {
	if i := strings.IndexByte(email, '@'); i > 0 {
		return email[:i]
	}
	return email
}

func discardEmail(email string) bool {
	lp := localPart(email)
	if discardMailbox[lp] {
		return true
	}
	for _, p := range []string{"noreply", "no-reply", "donotreply"} {
		if strings.Contains(lp, p) {
			return true
		}
	}
	// Platzhalter in Vorlagen, keine echten Adressen.
	domain := email[strings.IndexByte(email, '@')+1:]
	return domain == "example.com" && strings.HasPrefix(lp, "name") ||
		strings.HasSuffix(domain, ".png") || strings.HasSuffix(domain, ".jpg")
}

// ClassifyContext entscheidet für eine gefundene Adresse und ihren Kontext.
// keep=false heißt: verwerfen. application=true heißt: Bewerbungskontakt.
func ClassifyContext(email, context string) (keep, application bool) {
	email = normalizeEmail(email)
	if email == "" || discardEmail(email) {
		return false, false
	}
	if privacyRe.MatchString(context) {
		return false, false
	}
	switch ApplicationByMail(context) {
	case MailUnclear:
		return false, false
	case MailNo:
		return true, false
	}
	if applicationMailbox[localPart(email)] {
		return true, true
	}
	cleaned := formWords.ReplaceAllString(context, " ")
	if strongRe.MatchString(cleaned) {
		return true, true
	}
	// Rückfrage- und Ansprechpartner-Adressen bleiben Kontakt ohne Bewerbungsflag.
	return true, false
}

// ExtractContacts liest Adressen aus einem Freitext (z. B. der
// Stellenbeschreibung im JSON). Höchstens eine Adresse wird Bewerbungskontakt:
// die erste, die die Regeln erfüllt. Die Aussage des ganzen Textes zum
// Mailweg gilt für alle Adressen (GateContacts).
func ExtractContacts(text, src string) []Contact {
	text = strings.ReplaceAll(text, "\r\n", "\n")
	blocks := blockSplit.Split(text, -1)
	var cands []PageCandidate
	for i, b := range blocks {
		matches := emailRe.FindAllString(b, -1)
		if len(matches) == 0 {
			continue
		}
		ctx := b
		if i > 0 {
			prev := strings.TrimSpace(strings.Trim(strings.TrimSpace(blocks[i-1]), "*_# "))
			if strings.HasSuffix(prev, ":") {
				ctx = prev + "\n" + b
			}
		}
		for _, m := range matches {
			cands = append(cands, PageCandidate{Email: m, Context: ctx})
		}
	}
	return GateContacts(ContactsFromCandidates(cands, src), ApplicationByMail(text))
}

// GateContacts wendet die Aussage eines Bewerbungshinweises auf bereits
// bewertete Kontakte an: MailNo nimmt jedes Bewerbungsflag weg (die
// Adressen bleiben Kontakte für Rückfragen), MailUnclear verwirft alle
// Kontakte (im Zweifel kein Kontakt). MailYes und MailNone ändern nichts.
func GateContacts(cs []Contact, intent MailIntent) []Contact {
	switch intent {
	case MailUnclear:
		return nil
	case MailNo:
		out := make([]Contact, len(cs))
		copy(out, cs)
		for i := range out {
			out[i].IsApplication = false
		}
		return out
	}
	return cs
}

// ContactsFromCandidates bewertet Kandidaten (aus Text oder vom Worker).
func ContactsFromCandidates(cands []PageCandidate, src string) []Contact {
	seen := map[string]int{}
	var out []Contact
	haveApp := false
	for _, c := range cands {
		email := normalizeEmail(c.Email)
		if !emailRe.MatchString(email) || emailRe.FindString(email) != email {
			continue
		}
		keep, app := ClassifyContext(email, c.Context)
		if !keep {
			continue
		}
		if idx, dup := seen[email]; dup {
			if app && !haveApp {
				out[idx].IsApplication = true
				haveApp = true
			}
			continue
		}
		if app && haveApp {
			app = false
		}
		if app {
			haveApp = true
		}
		seen[email] = len(out)
		out = append(out, Contact{Kind: "email", Value: email, Source: src, IsApplication: app})
	}
	return out
}
