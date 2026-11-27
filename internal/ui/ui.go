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
	Data       any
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
	return tpl.ExecuteTemplate(w, "login", data)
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

func PrimerCSS() ([]byte, error) {
	return assets.FS.ReadFile("primer/primer.css")
}
