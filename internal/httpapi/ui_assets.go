package httpapi

import (
	"bytes"
	"net/http"

	"github.com/pierelucas/SpamThatJob/internal/ui"
)

// uiPage ist ein Alias, damit die Handler nicht das ui-Paket in jeder
// Signatur wiederholen.
type uiPage = ui.Page

func uiRender(w http.ResponseWriter, page string, data ui.Page) error {
	var buf bytes.Buffer
	if err := ui.Render(&buf, page, data); err != nil {
		http.Error(w, "template: "+err.Error(), http.StatusInternalServerError)
		return err
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, err := w.Write(buf.Bytes())
	return err
}

func uiRenderLogin(w http.ResponseWriter, data ui.Page) error {
	return ui.RenderLogin(w, data)
}

func (a *API) primerCSS(w http.ResponseWriter, r *http.Request) {
	b, err := ui.PrimerCSS()
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "text/css; charset=utf-8")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	_, _ = w.Write(b)
}

func (a *API) icon(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	if len(name) < 5 || name[len(name)-4:] != ".svg" {
		http.NotFound(w, r)
		return
	}
	b, err := ui.IconFile(name[:len(name)-4])
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "image/svg+xml")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	_, _ = w.Write(b)
}
