package source

import (
	"regexp"
	"strings"
)

// MailIntent ist die Aussage eines Textes darüber, ob eine Bewerbung per
// E-Mail erwünscht ist. Die eine Stelle für alle Quellen (BA, Mühlenkreis,
// EURES); ClassifyContext und ExtractContacts nutzen sie.
type MailIntent int

const (
	// MailNone: der Text sagt nichts über Bewerbungen per E-Mail.
	MailNone MailIntent = iota
	// MailYes: Bewerbung per E-Mail ist ausdrücklich erwünscht.
	MailYes
	// MailNo: Bewerbung per E-Mail ist ausgeschlossen (verneint, oder nur
	// ein anderer Weg ist erlaubt).
	MailNo
	// MailUnclear: widersprüchlich (Ja und Nein). Im Zweifel kein Kontakt.
	MailUnclear
)

func (m MailIntent) String() string {
	return [...]string{"none", "yes", "no", "unclear"}[m]
}

var (
	intentAddrRe = regexp.MustCompile(`(?i)(mailto:)?[a-z0-9._%+\-]+@[a-z0-9\-]+(?:\.[a-z0-9\-]+)*\.[a-z]{2,24}`)
	// Abkürzungen, deren Punkt keinen Satz beendet.
	intentAbbrRe = regexp.MustCompile(`(?i)\b(z\.\s?b|u\.\s?a|bzw|ggf|evtl|inkl|ca|bspw|e\.\s?g|i\.\s?e|etc|usw|vgl|nr|str)\.`)
	// Satzgrenzen. „sondern/but/instead“ trennen Gegensätze, damit „nicht
	// per Post, sondern per E-Mail“ Ja bleibt. Kommas trennen nur Teilsätze
	// innerhalb eines Satzes (siehe ApplicationByMail).
	intentSentenceRe = regexp.MustCompile(`(?i)[.!?;\n•·]+|\s(?:sondern|but|instead|stattdessen|vielmehr)\s`)
	intentCommaRe    = regexp.MustCompile(`,|\s[-–]\s`)
	intentMailRe     = regexp.MustCompile(`(?i)\be-?mails?\b|\bmails?\b|\be-?mail(?:ed|ing)\b|\bmailen\b|\bge-?mailt\b|mail-?adresse|e-?mail-?adresse|elektronisch\w*|\belectronic\w*`)
	// Verneinung im selben Teilsatz wie „E-Mail“.
	intentNegRe = regexp.MustCompile(`(?i)\b(nicht|kein|keine|keinen|keinem|keiner|nie|niemals|not|no|never|don't|dont|do not|does not|doesn't|cannot|can't|won't|will not|nein)\b|unerwünscht|ausgeschlossen|ignoriert|\bignored\b|abgelehnt|\brejected\b|\bunable\b`)
	// „nur/ausschließlich …“ mit einem anderen Weg als E-Mail.
	intentOnlyRe  = regexp.MustCompile(`(?i)\b(nur|ausschließlich|ausschliesslich|lediglich|only|exclusively|solely)\b`)
	intentOtherRe = regexp.MustCompile(`(?i)postalisch|\bper post\b|postweg|\bby post\b|\bschriftlich\b|in schriftform|\bportal\w*|\bonline\w*|formular\w*|\bwebsite\b|webseite|karriereseite|\bform\b|\bin person\b|persönlich`)
	// Ein verneinter Teilsatz über einen anderen Kanal („keine Anrufe“,
	// „nicht per Post“) betrifft den Mailweg nicht.
	intentOtherNegRe = regexp.MustCompile(`(?i)\bpost\b|postalisch|postweg|telefon\w*|anruf\w*|anrufen|\bcalls?\b|\bphone\w*|\bfax\w*|persönlich|in person|\bportal\w*|\bonline\w*|formular\w*|\bpapier\w*|\bpaper\b|\bmappe\w*|\bfolder\w*|\bbesuch\w*|\bvisit\w*|vorbeikommen|\bdrop[- ]?in`)
	// Teilsätze, die E-Mail nur für Rückfragen nennen, sagen nichts über
	// den Bewerbungsweg.
	intentQuestionRe = regexp.MustCompile(`(?i)\b(fragen|rückfragen|rueckfragen|questions?|queries|auskunft|auskünfte|inquir\w*|enquir\w*)\b`)
)

// ApplicationByMail liest aus einem Text, ob eine Bewerbung per E-Mail
// erwünscht ist. Der Text wird in Sätze geteilt (Satzzeichen, Zeilen,
// „sondern/but/instead“), ein Satz in Teilsätze (Komma, Gedankenstrich).
//
//   - Satz nennt E-Mail und ein Teilsatz verneint → Nein. Verneint der
//     Teilsatz ausdrücklich einen anderen Kanal („…, keine Anrufe“, „…, nicht
//     per Post“), bleibt der Mailweg unberührt.
//   - Teilsatz mit „nur/ausschließlich“ und einem anderen Weg (Post, Portal,
//     online), ohne E-Mail → Nein.
//   - Satz nennt E-Mail für Rückfragen („Fragen per E-Mail an …“) → keine
//     Aussage.
//   - Satz nennt E-Mail sonst → Ja („ausschließlich per E-Mail“ ebenso).
//
// Eine Verneinung in einem anderen Satz kippt ein eindeutiges Ja nicht.
// Ja und Nein zum Mailweg im selben Text ergeben MailUnclear.
func ApplicationByMail(text string) MailIntent {
	if strings.TrimSpace(text) == "" {
		return MailNone
	}
	t := intentAddrRe.ReplaceAllString(text, " ADRESSE ")
	t = intentAbbrRe.ReplaceAllStringFunc(t, func(m string) string { return strings.ReplaceAll(m, ".", "") })
	yes, no := false, false
	for _, sentence := range intentSentenceRe.Split(t, -1) {
		sentence = strings.TrimSpace(sentence)
		if sentence == "" {
			continue
		}
		clauses := intentCommaRe.Split(sentence, -1)
		// „nur/ausschließlich“ + anderer Kanal, ohne E-Mail im Teilsatz.
		for _, c := range clauses {
			if !intentMailRe.MatchString(c) && intentOnlyRe.MatchString(c) && intentOtherRe.MatchString(c) && !intentNegRe.MatchString(c) {
				no = true
			}
		}
		if !intentMailRe.MatchString(sentence) {
			continue
		}
		negated := false
		for _, c := range clauses {
			if !intentNegRe.MatchString(c) {
				continue
			}
			switch {
			case intentMailRe.MatchString(c):
				negated = true // „nicht per E-Mail“
			case intentOtherNegRe.MatchString(c):
				// „…, keine Anrufe“: anderer Kanal, Mailweg bleibt
			default:
				negated = true // „…, werden nicht berücksichtigt“
			}
		}
		switch {
		case negated:
			no = true
		case intentQuestionRe.MatchString(sentence):
			// E-Mail für Rückfragen: keine Aussage zum Bewerbungsweg
		default:
			yes = true
		}
	}
	switch {
	case yes && no:
		return MailUnclear
	case yes:
		return MailYes
	case no:
		return MailNo
	}
	return MailNone
}
