package app

import (
	"context"
	"errors"
	"fmt"
	"html"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/prompts"
)

var (
	ErrAlreadyApplied = errors.New("bereits beworben")
	ErrLLMNotReady    = errors.New("llm_not_configured")
	ErrNoEmail        = errors.New("keine Bewerbungsadresse")
)

// ClassifyJob setzt Kanal und Status aus den vorhandenen Kontakten. Es wird
// keine Adresse konstruiert. Nur `found` (ohne Detail) und `enriched` werden
// eingeordnet; `ready`, `blocked`, `skipped`, `needs_human` und
// `needs_contact` bleiben, wie sie sind. Statuswechsel laufen über
// TransitionJob und schreiben Ereignisse.
func (a *App) ClassifyJob(ctx context.Context, jobID int64) (string, error) {
	job, err := a.Store.Job(ctx, jobID)
	if err != nil {
		return "", err
	}
	switch job.Status {
	case "found":
		if err := a.Store.TransitionJob(ctx, jobID, "found", "enriched", "", "classify", "daemon", ""); err != nil {
			return "", err
		}
	case "enriched":
	default:
		return job.Status, nil
	}
	return a.classifyEnriched(ctx, jobID, "daemon", "")
}

// classifyEnriched ist die Kanalwahl aus §5.1 für eine `enriched` Stelle.
func (a *App) classifyEnriched(ctx context.Context, jobID int64, actor, sid string) (string, error) {
	job, err := a.Store.Job(ctx, jobID)
	if err != nil {
		return "", err
	}
	email, _ := a.Store.ApplicationEmail(ctx, jobID)
	preferEmail := true
	if v, ok, _ := a.Store.Setting(ctx, "prefer_email"); ok && v == "0" {
		preferEmail = false
	}
	channel, status := "", ""
	switch {
	case email != "" && preferEmail:
		channel, status = "email", "ready"
	case job.ExternalURL != "":
		channel, status = "portal", "ready"
	default:
		status = "needs_contact"
	}
	if err := a.Store.TransitionJob(ctx, jobID, "enriched", status, channel, "channel", actor, sid); err != nil {
		return "", err
	}
	return status, nil
}

func (a *App) Generate(ctx context.Context, jobID int64, actor, sessionID string) (int64, error) {
	if err := a.RequireReadyToDraft(ctx); err != nil {
		return 0, err
	}
	job, err := a.Store.Job(ctx, jobID)
	if err != nil {
		return 0, err
	}
	if job.Channel != "email" {
		return 0, ErrNoEmail
	}
	to, err := a.Store.ApplicationEmail(ctx, jobID)
	if err != nil {
		return 0, ErrNoEmail
	}
	span, ok, _ := a.Store.Setting(ctx, "dedup_days")
	days := 90
	if ok && span != "" {
		_, _ = fmt.Sscan(span, &days)
	}
	if hit, err := a.Store.DedupHit(ctx, job.PortalID, job.ExternalID, to, days, time.Now()); err != nil {
		return 0, err
	} else if hit {
		_ = a.Store.Transition(ctx, "job", jobID, "ready", "blocked", "dedup", "daemon", "")
		return 0, ErrAlreadyApplied
	}

	llm, err := a.llmFor(ctx)
	if err != nil {
		return 0, err
	}
	cvID, ok, _ := a.Store.ActiveCV(ctx)
	if !ok {
		return 0, ErrCVMissing
	}
	cv, err := a.Store.CV(ctx, cvID)
	if err != nil {
		return 0, err
	}
	templateID, err := a.ActiveTemplate(ctx)
	if err != nil {
		return 0, err
	}
	ruleID, _, _ := a.Store.Setting(ctx, "active_rule_id")
	var ruleIDInt int64
	_, _ = fmt.Sscan(ruleID, &ruleIDInt)
	samples, _ := a.Store.Samples(ctx)
	sampleText := ""
	var sampleID int64
	if len(samples) > 0 {
		sampleText = samples[0].BodyText
		sampleID = samples[0].ID
	}

	appID, err := a.Store.CreateApplication(ctx, store.Application{
		JobID:          jobID,
		Attempt:        1,
		Channel:        "email",
		Status:         "drafting",
		ToEmail:        to,
		Subject:        "Bewerbung als " + job.Title,
		TemplateID:     templateID,
		RuleID:         ruleIDInt,
		SampleID:       sampleID,
		CVId:           cvID,
		AgentSessionID: sessionID,
	})
	if err != nil {
		return 0, err
	}

	fail := func(reason string) (int64, error) {
		_ = a.Store.Transition(ctx, "application", appID, "drafting", "failed", reason, actor, sessionID)
		return appID, errors.New(reason)
	}

	prompt := buildPrompt(prompts.CoverLetter, job, cv, sampleText)
	content, err := llm.GenerateLetter(ctx, prompt)
	if err != nil {
		return fail("llm: " + err.Error())
	}

	data := document.LetterData{
		SenderName:        senderField(ctx, a, "name"),
		SenderStreet:      senderField(ctx, a, "street"),
		SenderZip:         senderField(ctx, a, "zip"),
		SenderCity:        senderField(ctx, a, "city"),
		SenderPhone:       senderField(ctx, a, "phone"),
		SenderEmail:       senderField(ctx, a, "email"),
		SenderPlace:       senderField(ctx, a, "place"),
		RecipientCompany:  job.Company,
		RecipientLocation: job.Location,
		Date:              document.GermanDate(time.Now()),
		Subject:           "Bewerbung als " + job.Title,
		Salutation:        content.Salutation,
		Paragraphs:        content.Paragraphs,
		Closing:           content.Closing,
		Name:              senderField(ctx, a, "name"),
	}
	dir := filepath.Join(a.DataDir, "artifacts", fmt.Sprint(appID))
	letterPath := filepath.Join(dir, "anschreiben.pdf")
	letterArt, err := a.Renderer.RenderLetter(ctx, templateID, data, letterPath)
	if err != nil {
		return fail("render_letter: " + err.Error())
	}

	cvPath := filepath.Join(dir, "lebenslauf.pdf")
	if err := a.copyOrRenderCV(ctx, cv, cvPath); err != nil {
		return fail("render_cv: " + err.Error())
	}
	cvInfo, err := os.Stat(cvPath)
	if err != nil {
		return fail("cv_missing")
	}
	cvSum, err := fileSHA(cvPath)
	if err != nil {
		return fail("cv_hash")
	}

	if err := a.Store.AddArtifact(ctx, appID, "anschreiben_pdf", letterArt.Path, letterArt.Bytes, letterArt.SHA256); err != nil {
		return fail("artifact_letter")
	}
	if err := a.Store.AddArtifact(ctx, appID, "lebenslauf_pdf", cvPath, cvInfo.Size(), cvSum); err != nil {
		return fail("artifact_cv")
	}

	body := htmlBody(content)
	if err := a.Store.SetApplicationBody(ctx, appID, body, plainBody(content)); err != nil {
		return fail("body")
	}
	if err := a.Store.Transition(ctx, "application", appID, "drafting", "drafted", "render", actor, sessionID); err != nil {
		return fail("draft")
	}
	return appID, nil
}

func (a *App) llmFor(ctx context.Context) (*document.LLM, error) {
	base, _, _ := a.Store.Setting(ctx, "llm_base_url")
	model, _, _ := a.Store.Setting(ctx, "llm_model")
	if base == "" || model == "" {
		return nil, ErrLLMNotReady
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return nil, err
	}
	if sec.LLM.APIKey == "" {
		return nil, ErrLLMNotReady
	}
	return &document.LLM{BaseURL: base, Model: model, APIKey: sec.LLM.APIKey}, nil
}

func (a *App) copyOrRenderCV(ctx context.Context, cv store.CV, dst string) error {
	if cv.AttachmentSource == "original" && cv.OriginalPath != "" {
		if err := os.MkdirAll(filepath.Dir(dst), 0o700); err != nil {
			return err
		}
		return copyFile(cv.OriginalPath, dst)
	}
	if cv.StructuredJSON == "" {
		return ErrCVMissing
	}
	data, err := ParseCV(cv.StructuredJSON)
	if err != nil {
		return err
	}
	_, err = a.Renderer.RenderCV(ctx, data, dst)
	return err
}

func buildPrompt(base string, job store.Job, cv store.CV, sample string) string {
	var b strings.Builder
	b.WriteString(base)
	b.WriteString("\n\nStelle: ")
	b.WriteString(job.Title)
	b.WriteString("\nFirma: ")
	b.WriteString(job.Company)
	b.WriteString("\nOrt: ")
	b.WriteString(job.Location)
	if job.RawJSON != "" {
		raw := job.RawJSON
		if len([]rune(raw)) > 4000 {
			raw = string([]rune(raw)[:4000])
		}
		b.WriteString("\nAuszug der Ausschreibung: ")
		b.WriteString(raw)
	}
	if cv.StructuredJSON != "" {
		structured := cv.StructuredJSON
		if len([]rune(structured)) > 4000 {
			structured = string([]rune(structured)[:4000])
		}
		b.WriteString("\nLebenslauf: ")
		b.WriteString(structured)
	} else {
		b.WriteString("\nLebenslauf: nur als Datei vorhanden. Erfinde keine Stationen.")
	}
	if sample != "" {
		b.WriteString("\nMuster (nur Stil): ")
		b.WriteString(sample)
	}
	return b.String()
}

func htmlBody(c document.LetterContent) string {
	var b strings.Builder
	b.WriteString("<p>")
	b.WriteString(html.EscapeString(c.Salutation))
	b.WriteString("</p>")
	for _, p := range c.Paragraphs {
		b.WriteString("<p>")
		b.WriteString(html.EscapeString(p))
		b.WriteString("</p>")
	}
	b.WriteString("<p>")
	b.WriteString(html.EscapeString(c.Closing))
	b.WriteString("</p>")
	return b.String()
}

func plainBody(c document.LetterContent) string {
	return c.Salutation + "\n\n" + strings.Join(c.Paragraphs, "\n\n") + "\n\n" + c.Closing
}

func senderField(ctx context.Context, a *App, field string) string {
	s, _ := a.Store.Sender(ctx)
	switch field {
	case "name":
		return s.Name
	case "street":
		return s.Street
	case "zip":
		return s.Zip
	case "city":
		return s.City
	case "phone":
		return s.Phone
	case "email":
		return s.Email
	case "place":
		return s.Place
	}
	return ""
}
