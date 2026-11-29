package app

import (
	"context"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/imap"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func (a *App) Applications(ctx context.Context, status string) ([]store.ApplicationRow, error) {
	return a.Store.Applications(ctx, status)
}

// Resend legt einen neuen Versuch an, kopiert die vorhandenen PDFs und
// schreibt neue Dedup-Zeilen. Das ist die einzige Umgehung der Sperre.
func (a *App) Resend(ctx context.Context, applicationID, smtpAccountID int64) (int64, error) {
	old, err := a.Store.Application(ctx, applicationID)
	if err != nil {
		return 0, err
	}
	switch old.Status {
	case "sent", "bounced", "failed", "uncertain":
	default:
		//lint:ignore ST1005 die Meldung erscheint wörtlich in der UI
		return 0, fmt.Errorf("Status %s erlaubt kein Neuversenden", old.Status)
	}
	arts, err := a.Store.Artifacts(ctx, applicationID)
	if err != nil {
		return 0, err
	}
	if len(arts) < 2 {
		return 0, fmt.Errorf("PDFs fehlen")
	}
	if smtpAccountID == 0 {
		accounts, err := a.Store.Accounts(ctx)
		if err != nil || len(accounts) == 0 {
			return 0, fmt.Errorf("kein Mailkonto")
		}
		smtpAccountID = accounts[0].ID
	}
	attempt, err := a.Store.MaxAttempt(ctx, old.JobID)
	if err != nil {
		return 0, err
	}
	if attempt < old.Attempt {
		attempt = old.Attempt
	}
	now := time.Now()
	newID, err := a.Store.CreateApplication(ctx, store.Application{
		JobID:         old.JobID,
		Attempt:       attempt + 1,
		Channel:       old.Channel,
		Status:        "queued",
		ToEmail:       old.ToEmail,
		Subject:       old.Subject,
		BodyText:      old.BodyText,
		BodyHTML:      old.BodyHTML,
		TemplateID:    old.TemplateID,
		RuleID:        old.RuleID,
		SampleID:      old.SampleID,
		CVId:          old.CVId,
		SMTPAccountID: smtpAccountID,
		QueuedAt:      now.UTC().Format(time.RFC3339),
		ManualResend:  true,
	})
	if err != nil {
		return 0, err
	}

	dir := filepath.Join(a.DataDir, "artifacts", fmt.Sprint(newID))
	if err := os.MkdirAll(dir, 0o700); err != nil {
		_ = a.Store.DeleteApplication(ctx, newID)
		return 0, err
	}
	for _, art := range arts {
		dst := filepath.Join(dir, filepath.Base(art.Path))
		if err := copyFile(art.Path, dst); err != nil {
			_ = a.Store.DeleteApplication(ctx, newID)
			return 0, err
		}
		info, err := os.Stat(dst)
		if err != nil {
			_ = a.Store.DeleteApplication(ctx, newID)
			return 0, err
		}
		if err := a.Store.AddArtifact(ctx, newID, art.Kind, dst, info.Size(), art.SHA256); err != nil {
			_ = a.Store.DeleteApplication(ctx, newID)
			return 0, err
		}
	}
	if err := a.Store.InsertDedupForApplication(ctx, newID, now); err != nil {
		return newID, err
	}
	return newID, nil
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

func (a *App) TestIMAP(ctx context.Context, id int64) error {
	acc, err := a.Store.Account(ctx, id)
	if err != nil {
		return err
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	password := sec.SMTP[fmt.Sprint(id)].IMAPPassword
	if password == "" {
		password = sec.SMTP[fmt.Sprint(id)].Password
	}
	return imap.TestConnection(acc.IMAPHost, acc.IMAPPort, acc.IMAPUser(), password)
}
