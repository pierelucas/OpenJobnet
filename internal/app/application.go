package app

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

var (
	ErrSenderIncomplete = errors.New("sender_incomplete")
	ErrCVMissing        = errors.New("cv_missing")
	ErrTooLarge         = errors.New("file_too_large")
	ErrNotPDF           = errors.New("not_pdf")
)

func (a *App) Settings(ctx context.Context) (map[string]string, error) {
	return a.Store.Settings(ctx)
}

func (a *App) Sender(ctx context.Context) (store.SenderIdentity, error) {
	return a.Store.Sender(ctx)
}

func (a *App) SaveSender(ctx context.Context, s store.SenderIdentity) error {
	return a.Store.SaveSender(ctx, s)
}

func (a *App) ActiveTemplate(ctx context.Context) (string, error) {
	v, ok, err := a.Store.Setting(ctx, "active_template_id")
	if err != nil {
		return "", err
	}
	if !ok || v == "" {
		return "din5008-a", nil
	}
	return v, nil
}

func (a *App) SetActiveTemplate(ctx context.Context, id string) error {
	switch id {
	case "din5008-a", "din5008-b", "plain":
		return a.Store.SetSetting(ctx, "active_template_id", id)
	default:
		return fmt.Errorf("unknown template %q", id)
	}
}

func (a *App) AgentMaySend(ctx context.Context) (bool, error) {
	v, ok, err := a.Store.Setting(ctx, "agent_may_send")
	return ok && v == "1", err
}

func (a *App) SetAgentMaySend(ctx context.Context, enabled bool) error {
	v := "0"
	if enabled {
		v = "1"
	}
	return a.Store.SetSetting(ctx, "agent_may_send", v)
}

// RequireReadyToDraft prüft Absender und aktiven Lebenslauf. Fehlt eins,
// wird nicht erzeugt.
func (a *App) RequireReadyToDraft(ctx context.Context) error {
	sender, err := a.Store.Sender(ctx)
	if err != nil {
		return err
	}
	if !sender.Complete() {
		return ErrSenderIncomplete
	}
	if _, ok, err := a.Store.ActiveCV(ctx); err != nil {
		return err
	} else if !ok {
		return ErrCVMissing
	}
	return nil
}

func (a *App) CVs(ctx context.Context) ([]store.CV, error) {
	return a.Store.CVs(ctx)
}

func (a *App) CV(ctx context.Context, id int64) (store.CV, error) {
	return a.Store.CV(ctx, id)
}

func (a *App) SetActiveCV(ctx context.Context, id int64) error {
	if _, err := a.Store.CV(ctx, id); err != nil {
		return err
	}
	return a.Store.SetActiveCV(ctx, id)
}

func (a *App) UploadCV(ctx context.Context, name string, data []byte) (store.CV, error) {
	var out store.CV
	if len(data) == 0 {
		return out, ErrNotPDF
	}
	if len(data) > 10<<20 {
		return out, ErrTooLarge
	}
	if !strings.HasPrefix(string(data[:min(5, len(data))]), "%PDF-") {
		return out, ErrNotPDF
	}
	dir := filepath.Join(a.DataDir, "artifacts", "cv")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return out, err
	}
	now := time.Now().UTC()
	filename := fmt.Sprintf("%s.pdf", now.Format("20060102T150405.000000000"))
	path := filepath.Join(dir, filename)
	if err := os.WriteFile(path, data, 0o600); err != nil {
		return out, err
	}
	sum := sha256Hex(data)
	if name == "" {
		name = "Lebenslauf"
	}
	id, err := a.Store.CreateCV(ctx, name, path, sum, now.Format(time.RFC3339))
	if err != nil {
		os.Remove(path)
		return out, err
	}
	return a.Store.CV(ctx, id)
}

func (a *App) SetCVStructured(ctx context.Context, id int64, structuredJSON string) error {
	if _, err := a.Store.CV(ctx, id); err != nil {
		return err
	}
	data, err := ParseCV(structuredJSON)
	if err != nil {
		return err
	}
	out := filepath.Join(a.DataDir, "artifacts", "cv", fmt.Sprintf("cv-%d-rendered.pdf", id))
	if _, err := a.Renderer.RenderCV(ctx, data, out); err != nil {
		return err
	}
	return a.Store.UpdateCV(ctx, id, structuredJSON, "rendered", time.Now().UTC().Format(time.RFC3339))
}

func (a *App) UseOriginalCV(ctx context.Context, id int64) error {
	cv, err := a.Store.CV(ctx, id)
	if err != nil {
		return err
	}
	if cv.OriginalPath == "" {
		return store.ErrNotFound
	}
	return a.Store.UpdateCV(ctx, id, cv.StructuredJSON, "original", time.Now().UTC().Format(time.RFC3339))
}

func (a *App) RenderCVPreview(ctx context.Context, id int64) (string, error) {
	cv, err := a.Store.CV(ctx, id)
	if err != nil {
		return "", err
	}
	if cv.AttachmentSource == "original" && cv.OriginalPath != "" {
		return cv.OriginalPath, nil
	}
	if cv.StructuredJSON == "" {
		return "", ErrCVMissing
	}
	data, err := ParseCV(cv.StructuredJSON)
	if err != nil {
		return "", err
	}
	out := filepath.Join(a.DataDir, "artifacts", "cv", fmt.Sprintf("cv-%d-preview.pdf", id))
	if _, err := a.Renderer.RenderCV(ctx, data, out); err != nil {
		return "", err
	}
	return out, nil
}

func (a *App) LetterPreview(ctx context.Context, templateID string) (string, error) {
	sender, err := a.Store.Sender(ctx)
	if err != nil {
		return "", err
	}
	tpl := templateID
	if tpl == "" {
		tpl, err = a.ActiveTemplate(ctx)
		if err != nil {
			return "", err
		}
	}
	data := document.LetterData{
		SenderName:        sender.Name,
		SenderStreet:      sender.Street,
		SenderZip:         sender.Zip,
		SenderCity:        sender.City,
		SenderPhone:       sender.Phone,
		SenderEmail:       sender.Email,
		SenderPlace:       sender.Place,
		RecipientCompany:  "Beispiel GmbH",
		RecipientLocation: "32423 Minden",
		Date:              document.GermanDate(time.Now()),
		Subject:           "Bewerbung als Beispiel",
		Salutation:        "Sehr geehrte Damen und Herren,",
		Paragraphs:        document.DefaultParagraphs("Beispiel GmbH", "Beispiel"),
		Closing:           document.Closing(),
		Name:              sender.Name,
	}
	out := filepath.Join(a.DataDir, "artifacts", "preview", fmt.Sprintf("anschreiben-%s.pdf", tpl))
	artifact, err := a.Renderer.RenderLetter(ctx, tpl, data, out)
	if err != nil {
		return "", err
	}
	return artifact.Path, nil
}

func (a *App) Samples(ctx context.Context) ([]store.Sample, error) {
	return a.Store.Samples(ctx)
}

func (a *App) CreateSample(ctx context.Context, name, body string) error {
	if strings.TrimSpace(name) == "" || strings.TrimSpace(body) == "" {
		return fmt.Errorf("name und Text sind Pflicht")
	}
	_, err := a.Store.CreateSample(ctx, name, body, time.Now().UTC().Format(time.RFC3339))
	return err
}

func (a *App) DeleteSample(ctx context.Context, id int64) error {
	return a.Store.DeleteSample(ctx, id)
}

func (a *App) Rules(ctx context.Context) ([]store.Rule, error) {
	return a.Store.Rules(ctx)
}

func (a *App) CreateRule(ctx context.Context, r store.Rule) error {
	if r.Name == "" || r.Language == "" || r.MaxChars <= 0 || r.RequiredSectionsJSON == "" {
		return fmt.Errorf("name, sprache, länge und abschnitte sind pflicht")
	}
	_, err := a.Store.CreateRule(ctx, r)
	return err
}

func (a *App) DeleteRule(ctx context.Context, id int64) error {
	return a.Store.DeleteRule(ctx, id)
}

// PortalList zeigt nur Portale mit registriertem Adapter (§4.1, §19).
func (a *App) PortalList(ctx context.Context) ([]map[string]any, error) {
	list, err := a.Store.PortalList(ctx)
	if err != nil || a.Sources == nil {
		return list, err
	}
	out := list[:0]
	for _, p := range list {
		if id, _ := p["id"].(string); a.Sources.Has(id) {
			out = append(out, p)
		}
	}
	return out, nil
}

func (a *App) ActiveCV(ctx context.Context) (int64, bool, error) {
	return a.Store.ActiveCV(ctx)
}

func min(a, b int) int {
	if a < b {
		return a
	}
	return b
}
