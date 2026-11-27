package mail

import (
	"context"
	"fmt"
	"time"

	gomail "github.com/wneessen/go-mail"

	"github.com/pierelucas/SpamThatJob/internal/store"
)

// TestConnection öffnet und schließt die SMTP-Verbindung. Es wird keine Mail
// gesendet.
func TestConnection(ctx context.Context, acc store.Account, password string) error {
	opts := []gomail.Option{
		gomail.WithPort(acc.Port),
		gomail.WithTimeout(15 * time.Second),
	}
	if acc.Username != "" {
		opts = append(opts,
			gomail.WithSMTPAuth(gomail.SMTPAuthPlain),
			gomail.WithUsername(acc.Username),
			gomail.WithPassword(password),
		)
	}
	client, err := gomail.NewClient(acc.Host, opts...)
	if err != nil {
		return err
	}
	if err := client.DialWithContext(ctx); err != nil {
		return fmt.Errorf("SMTP: %w", err)
	}
	return client.Close()
}

// TestIMAP ist ein Platzhalter bis zum IMAP-Poller. Er sendet nie eine Mail.
func TestIMAP(host string, port int) error {
	if host == "" || port < 1 {
		return fmt.Errorf("IMAP nicht konfiguriert")
	}
	return nil
}
