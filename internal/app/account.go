package app

import (
	"context"
	"errors"
	"fmt"

	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

func (a *App) Accounts(ctx context.Context) ([]store.Account, error) {
	return a.Store.Accounts(ctx)
}

func (a *App) Account(ctx context.Context, id int64) (store.Account, error) {
	return a.Store.Account(ctx, id)
}

func (a *App) CreateAccount(ctx context.Context, in store.Account, password, imapPassword string) (int64, error) {
	if err := validateAccount(in); err != nil {
		return 0, err
	}
	id, err := a.Store.CreateAccount(ctx, in)
	if err != nil {
		return 0, err
	}
	return id, a.writeAccountSecret(id, password, imapPassword)
}

func (a *App) UpdateAccount(ctx context.Context, in store.Account, password, imapPassword string) error {
	if err := validateAccount(in); err != nil {
		return err
	}
	if err := a.Store.UpdateAccount(ctx, in); err != nil {
		return err
	}
	if password == "" && imapPassword == "" {
		return nil
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	cur := sec.SMTP[fmt.Sprint(in.ID)]
	if password != "" {
		cur.Password = password
	}
	if imapPassword != "" {
		cur.IMAPPassword = imapPassword
	}
	sec.SMTP[fmt.Sprint(in.ID)] = cur
	return secret.Save(a.SecretsPath, sec)
}

// SetAccountSecret ändert nur die Zugangsdaten, nicht die Kontometadaten.
func (a *App) SetAccountSecret(ctx context.Context, id int64, password, imapPassword string) error {
	if _, err := a.Store.Account(ctx, id); err != nil {
		return err
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	cur := sec.SMTP[fmt.Sprint(id)]
	if password != "" {
		cur.Password = password
	}
	if imapPassword != "" {
		cur.IMAPPassword = imapPassword
	}
	sec.SMTP[fmt.Sprint(id)] = cur
	return secret.Save(a.SecretsPath, sec)
}

func (a *App) writeAccountSecret(id int64, password, imapPassword string) error {
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	sec.SMTP[fmt.Sprint(id)] = secret.AccountSecret{Password: password, IMAPPassword: imapPassword}
	return secret.Save(a.SecretsPath, sec)
}

func (a *App) DeleteAccount(ctx context.Context, id int64) error {
	if err := a.Store.DeleteAccount(ctx, id); err != nil {
		return err
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	delete(sec.SMTP, fmt.Sprint(id))
	return secret.Save(a.SecretsPath, sec)
}

func validateAccount(a store.Account) error {
	if a.Host == "" || a.Port < 1 || a.Port > 65535 {
		return fmt.Errorf("SMTP-Host oder Port fehlt")
	}
	if a.FromAddress == "" || a.Username == "" {
		//lint:ignore ST1005 die Meldung erscheint wörtlich in der UI
		return errors.New("Absender oder Benutzer fehlt")
	}
	if a.DailyCap < 1 {
		//lint:ignore ST1005 die Meldung erscheint wörtlich in der UI
		return errors.New("Tageslimit muss mindestens 1 sein")
	}
	if a.MinIntervalSeconds < 20 {
		//lint:ignore ST1005 die Meldung erscheint wörtlich in der UI
		return errors.New("Mindestabstand muss mindestens 20 Sekunden sein")
	}
	return nil
}

func (a *App) SenderFor(ctx context.Context, id int64) (mail.Sender, store.Account, error) {
	acc, err := a.Store.Account(ctx, id)
	if err != nil {
		return nil, acc, err
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return nil, acc, err
	}
	password := sec.SMTP[fmt.Sprint(id)].Password
	return &mail.SmtpSender{
		Host:     acc.Host,
		Port:     acc.Port,
		Username: acc.Username,
		Password: password,
		From:     acc.FromAddress,
	}, acc, nil
}

func (a *App) TestAccount(ctx context.Context, id int64) error {
	acc, err := a.Store.Account(ctx, id)
	if err != nil {
		return err
	}
	sec, err := secret.Load(a.SecretsPath)
	if err != nil {
		return err
	}
	return mail.TestConnection(ctx, acc, sec.SMTP[fmt.Sprint(id)].Password)
}
