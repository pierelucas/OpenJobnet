package imap

import (
	"context"
	"fmt"
	"io"
	"log"
	"time"

	"github.com/emersion/go-imap"
	"github.com/emersion/go-imap/client"

	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type Poller struct {
	Store       *store.Store
	SecretsPath string
	Interval    time.Duration
	Log         *log.Logger
}

func (p *Poller) Run(ctx context.Context) {
	interval := p.Interval
	if interval <= 0 {
		interval = 5 * time.Minute
	}
	// Kurz warten, damit der Daemon zuerst den Listener bindet.
	select {
	case <-ctx.Done():
		return
	case <-time.After(10 * time.Second):
	}
	for {
		p.pollAll(ctx)
		select {
		case <-ctx.Done():
			return
		case <-time.After(interval):
		}
	}
}

func (p *Poller) pollAll(ctx context.Context) {
	accounts, err := p.Store.Accounts(ctx)
	if err != nil {
		p.logf("accounts: %v", err)
		return
	}
	sec, err := secret.Load(p.SecretsPath)
	if err != nil {
		p.logf("secrets: %v", err)
		return
	}
	for _, acc := range accounts {
		if acc.IMAPHost == "" || acc.IMAPPort == 0 {
			continue
		}
		password := sec.SMTP[fmt.Sprint(acc.ID)].IMAPPassword
		if password == "" {
			password = sec.SMTP[fmt.Sprint(acc.ID)].Password
		}
		if err := p.PollAccount(ctx, acc, password); err != nil {
			p.logf("poll %d: %v", acc.ID, err)
		}
	}
}

// PollAccount liest nur ungelesene DSNs aus INBOX. Andere Mails werden weder
// gespeichert noch angezeigt.
func (p *Poller) PollAccount(ctx context.Context, acc store.Account, password string) error {
	addr := fmt.Sprintf("%s:%d", acc.IMAPHost, acc.IMAPPort)
	c, err := client.DialTLS(addr, nil)
	if err != nil {
		return err
	}
	defer c.Logout()
	if err := c.Login(acc.IMAPUser(), password); err != nil {
		return err
	}
	mbox, err := c.Select("INBOX", false)
	if err != nil {
		return err
	}
	if mbox.Messages == 0 {
		return nil
	}

	criteria := imap.NewSearchCriteria()
	criteria.WithoutFlags = []string{imap.SeenFlag}
	uids, err := c.UidSearch(criteria)
	if err != nil {
		return err
	}
	if len(uids) == 0 {
		return nil
	}

	seqset := new(imap.SeqSet)
	seqset.AddNum(uids...)
	section := &imap.BodySectionName{}
	items := []imap.FetchItem{imap.FetchUid, section.FetchItem()}
	messages := make(chan *imap.Message, 10)
	done := make(chan error, 1)
	go func() { done <- c.UidFetch(seqset, items, messages) }()

	for msg := range messages {
		select {
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
		r := msg.GetBody(section)
		if r == nil {
			continue
		}
		raw, err := io.ReadAll(io.LimitReader(r, 512<<10))
		if err != nil {
			continue
		}
		id, reason, ok := ParseDSN(raw)
		if !ok {
			continue
		}
		if hit, err := p.Store.MarkBouncedByMessageID(ctx, id, reason, time.Now()); err == nil && hit {
			p.logf("bounced %s", id)
		}
	}
	if err := <-done; err != nil {
		return err
	}

	// Nur die gelesenen DSNs als gelesen markieren.
	if err := c.UidStore(seqset, imap.FormatFlagsOp(imap.AddFlags, true), []interface{}{imap.SeenFlag}, nil); err != nil {
		return err
	}
	return nil
}

func (p *Poller) logf(format string, args ...any) {
	if p.Log != nil {
		p.Log.Printf(format, args...)
	}
}
