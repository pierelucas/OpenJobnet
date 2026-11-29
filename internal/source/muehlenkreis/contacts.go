package muehlenkreis

import (
	"html"
	"regexp"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/source"
)

// Kontakt-Extraktion für eigene Inserate (page=top). Es gelten die Regeln
// aus internal/source/contacts.go, mit drei Einschränkungen für diese
// Vorlage:
//
//   - Der Block „Das Stellenangebot betreut“ und die Fußzeile nennen das
//     Jobcenter, nicht den Arbeitgeber. Diese Adressen werden verworfen.
//   - Die Adresse im Arbeitgeber-Block (#contact-email) ist nur dann
//     Bewerbungskontakt, wenn der Abschnitt „Bewerbungsverfahren“
//     (#job-content-text3) eine Bewerbung per E-Mail nennt
//     (source.ApplicationByMail = MailYes, Verneinungen zählen nicht). Sonst
//     ist sie ein Kontakt ohne Bewerbungsflag (Rückfragen).
//   - Verneint der Anzeigentext den Mailweg, hat keine Adresse ein
//     Bewerbungsflag; ist er widersprüchlich, gibt es keinen Kontakt
//     (source.GateContacts).
//   - Adressen im Anzeigentext werden wie bei der BA nach Absatz bewertet.

var (
	commentRe   = regexp.MustCompile(`(?s)<!--.*?-->`)
	scriptRe    = regexp.MustCompile(`(?is)<(script|style)[^>]*>.*?</(script|style)>`)
	blockTagRe  = regexp.MustCompile(`(?i)<\s*(br|/p|/div|/li|/h[1-6]|/tr|/ul|/ol)\b[^>]*>`)
	tagRe       = regexp.MustCompile(`<[^>]+>`)
	mailtoRe    = regexp.MustCompile(`(?i)href="mailto:([^"?]+)`)
	emailRe     = regexp.MustCompile(`(?i)[a-z0-9._%+\-]+@[a-z0-9\-]+(?:\.[a-z0-9\-]+)*\.[a-z]{2,24}`)
	spaceRe     = regexp.MustCompile(`[ \t\x{00a0}]+`)
	blankRunRe  = regexp.MustCompile(`\n\s*\n\s*`)
	betreutRe   = regexp.MustCompile(`(?is)<h2>\s*Das Stellenangebot betreut\s*</h2>`)
	footerRe    = regexp.MustCompile(`(?is)<div id="footer"`)
	contactRe   = regexp.MustCompile(`(?is)<div id="job-content-contact"[^>]*>`)
	text3Re     = regexp.MustCompile(`(?is)<div id="job-content-text3"[^>]*>(.*?)</div>`)
	contactMail = regexp.MustCompile(`(?is)<span id="contact-email"[^>]*>(.*?)</span>\s*</p>`)
)

func toText(s string) string {
	s = blockTagRe.ReplaceAllString(s, "\n\n")
	s = tagRe.ReplaceAllString(s, " ")
	s = html.UnescapeString(s)
	s = spaceRe.ReplaceAllString(s, " ")
	s = blankRunRe.ReplaceAllString(s, "\n\n")
	return strings.TrimSpace(s)
}

// ContactsFromAd liest die Kontakte aus dem HTML eines eigenen Inserats.
func ContactsFromAd(page string) []source.Contact {
	page = commentRe.ReplaceAllString(page, "")
	page = scriptRe.ReplaceAllString(page, "")
	if loc := footerRe.FindStringIndex(page); loc != nil {
		page = page[:loc[0]]
	}
	body, contact := page, ""
	if loc := contactRe.FindStringIndex(page); loc != nil {
		body, contact = page[:loc[0]], page[loc[1]:]
	}
	if loc := betreutRe.FindStringIndex(contact); loc != nil {
		contact = contact[:loc[0]]
	}

	verfahren := ""
	if m := text3Re.FindStringSubmatch(body); m != nil {
		verfahren = toText(m[1])
	}
	// Zuerst der Arbeitgeber-Block: er ist die vom Inserat genannte Adresse.
	var cands []source.PageCandidate
	ctx := "Arbeitgeber"
	if source.ApplicationByMail(verfahren) == source.MailYes {
		ctx = "Bewerbungsverfahren:\n" + verfahren
	}
	if m := contactMail.FindStringSubmatch(contact); m != nil {
		for _, e := range addresses(m[1]) {
			cands = append(cands, source.PageCandidate{Email: e, Context: ctx, Mailto: true})
		}
	}
	// Weitere Adressen im Arbeitgeber-Block (ohne #contact-email) zählen nur
	// als Kontakt nach ihrem eigenen Kontext.
	for _, e := range addresses(contactMail.ReplaceAllString(contact, "")) {
		cands = append(cands, source.PageCandidate{Email: e, Context: "Arbeitgeber"})
	}
	out := source.ContactsFromCandidates(cands, "api")
	// Anzeigentext nach Absätzen, wie bei der BA.
	text := toText(body)
	for _, c := range source.ExtractContacts(text, "api") {
		out = mergeContact(out, c)
	}
	return source.GateContacts(out, source.ApplicationByMail(text))
}

func addresses(fragment string) []string {
	seen := map[string]bool{}
	var out []string
	for _, m := range mailtoRe.FindAllStringSubmatch(fragment, -1) {
		e := strings.ToLower(strings.TrimSpace(html.UnescapeString(m[1])))
		if !seen[e] {
			seen[e] = true
			out = append(out, e)
		}
	}
	for _, e := range emailRe.FindAllString(toText(fragment), -1) {
		e = strings.ToLower(strings.TrimRight(e, "."))
		if !seen[e] {
			seen[e] = true
			out = append(out, e)
		}
	}
	return out
}

// mergeContact hängt c an, ohne Duplikate und ohne zweite Bewerbungsadresse.
func mergeContact(list []source.Contact, c source.Contact) []source.Contact {
	haveApp := false
	for _, x := range list {
		haveApp = haveApp || x.IsApplication
	}
	for i, x := range list {
		if x.Value == c.Value {
			if c.IsApplication && !haveApp {
				list[i].IsApplication = true
			}
			return list
		}
	}
	if c.IsApplication && haveApp {
		c.IsApplication = false
	}
	return append(list, c)
}
