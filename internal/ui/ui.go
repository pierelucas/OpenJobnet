// Package ui rendert die Control-UI. Primer kommt als CSS aus dem Binary.
package ui

import (
	"embed"
	"html/template"
	"io"
	"strings"

	"github.com/pierelucas/SpamThatJob/assets"
)

//go:embed templates/*.html handover.css
var FS embed.FS

type Page struct {
	Title      string
	Active     string
	Flash      string
	FlashKind  string
	Headless   bool
	HandoverID int64
	RunStatus  string
	// HandoverActive: ein VNC-Handover ist offen (Captcha oder Login).
	HandoverActive bool
	HandoverReason string
	// Anmeldung: abgelaufene Portal-Sitzungen und wartende Arbeit.
	LoginExpired     int
	LoginWaitingJobs int
	LoginWaitingRuns int
	Data             any
}

func Render(w io.Writer, page string, data Page) error {
	tpl, err := template.New("layout").Funcs(template.FuncMap{
		"icon": Icon,
	}).ParseFS(FS, "templates/layout.html", "templates/"+page+".html")
	if err != nil {
		return err
	}
	return tpl.ExecuteTemplate(w, "layout", data)
}

func RenderLogin(w io.Writer, data Page) error {
	tpl, err := template.New("login").Funcs(template.FuncMap{
		"icon": Icon,
	}).ParseFS(FS, "templates/login.html")
	if err != nil {
		return err
	}
	// ParseFS benennt die Vorlage nach der Datei. "login" wäre die leere Wurzel.
	return tpl.ExecuteTemplate(w, "login.html", data)
}

// Icon liefert ein eingebettetes Octicon als SVG.
func Icon(name string) template.HTML {
	b, err := assets.FS.ReadFile("octicons/" + name + ".svg")
	if err != nil {
		return ""
	}
	s := string(b)
	s = strings.Replace(s, "<svg ", `<svg class="octicon" aria-hidden="true" `, 1)
	return template.HTML(s)
}

// PrimerCSS liefert primer.css und die Komponenten, die Primer CSS 22 nicht
// mehr enthält (Box, flash, blankslate, Label, ...), als eine Datei.
func PrimerCSS() ([]byte, error) {
	base, err := assets.FS.ReadFile("primer/primer.css")
	if err != nil {
		return nil, err
	}
	extra, err := assets.FS.ReadFile("primer/components.css")
	if err != nil {
		return nil, err
	}
	return append(append(base, '\n'), extra...), nil
}
