package queue

import (
	"context"
	"errors"
	"fmt"
	"log"
	"math/rand"
	"sync"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type Factory func(account store.Account, password string) mail.Sender

type Sender struct {
	Store       *store.Store
	SecretsPath string
	Factory     Factory
	Now         func() time.Time
	Jitter      func() time.Duration
	Log         *log.Logger

	mu sync.Mutex
}

func New(st *store.Store, secretsPath string, factory Factory) *Sender {
	if factory == nil {
		factory = func(account store.Account, password string) mail.Sender {
			return &mail.SmtpSender{
				Host:     account.Host,
				Port:     account.Port,
				Username: account.Username,
				Password: password,
				From:     account.FromAddress,
			}
		}
	}
	return &Sender{
		Store:       st,
		SecretsPath: secretsPath,
		Factory:     factory,
		Now:         time.Now,
		Jitter: func() time.Duration {
			return time.Duration(rand.Int63n(int64(15 * time.Second)))
		},
	}
}

// SendOnce beansprucht und sendet höchstens eine Bewerbung. Der Mutex ist
// global: zwei Konten senden nie gleichzeitig.
func (s *Sender) SendOnce(ctx context.Context, accountID int64) (bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	now := s.Now()
	claim, err := s.Store.ClaimNext(ctx, accountID, now)
	if errors.Is(err, store.ErrNoWork) || errors.Is(err, store.ErrLimit) {
		return false, nil
	}
	if err != nil {
		return false, err
	}

	fail := func(reason string) {
		if e := s.Store.MarkFailed(ctx, claim.ApplicationID, reason, s.Now()); e != nil {
			s.logf("mark failed %d: %v", claim.ApplicationID, e)
		}
	}

	acc, err := s.Store.Account(ctx, accountID)
	if err != nil {
		fail("account: " + err.Error())
		return true, err
	}
	sec, err := secret.Load(s.SecretsPath)
	if err != nil {
		fail("secrets: " + err.Error())
		return true, err
	}

	var letter, cv string
	for _, a := range claim.Artifacts {
		switch a.Kind {
		case "anschreiben_pdf":
			letter = a.Path
		case "lebenslauf_pdf":
			cv = a.Path
		}
	}
	if letter == "" || cv == "" {
		fail("artifact_missing")
		return true, errors.New("artifact_missing")
	}

	sender := s.Factory(acc, sec.SMTP[fmt.Sprint(accountID)].Password)
	msg := mail.Outbound{
		From:      acc.FromAddress,
		To:        claim.To,
		Subject:   claim.Subject,
		Text:      "Guten Tag,\n\nanbei sende ich Ihnen meine Bewerbung als PDF.\n\nMit freundlichen Grüßen\n",
		MessageID: claim.MessageID,
		Attachments: []mail.Attachment{
			{Name: "Anschreiben.pdf", Path: letter},
			{Name: "Lebenslauf.pdf", Path: cv},
		},
	}

	providerID, err := sender.Send(ctx, msg)
	if err != nil {
		if ctx.Err() != nil {
			_ = s.Store.MarkUncertain(ctx, claim.ApplicationID, "interrupted", s.Now())
			_ = s.Store.InsertDedupForApplication(ctx, claim.ApplicationID, s.Now())
			return true, ctx.Err()
		}
		fail(err.Error())
		return true, err
	}

	if err := s.Store.MarkSent(ctx, claim.ApplicationID, claim.MessageID, providerID, s.Now()); err != nil {
		return true, err
	}
	if err := s.Store.InsertDedupForApplication(ctx, claim.ApplicationID, s.Now()); err != nil {
		return true, err
	}
	s.logf("sent application %d", claim.ApplicationID)
	return true, nil
}

// Run arbeitet alle Konten nacheinander ab. Es gibt keinen parallelen
// Versand und keinen stillen Retry nach einem Abbruch.
func (s *Sender) Run(ctx context.Context) {
	const idle = 5 * time.Second
	for {
		if ctx.Err() != nil {
			return
		}
		accounts, err := s.Store.Accounts(ctx)
		if err != nil {
			s.logf("accounts: %v", err)
			select {
			case <-ctx.Done():
				return
			case <-time.After(30 * time.Second):
				continue
			}
		}

		sentSomething := false
		for _, acc := range accounts {
			sent, err := s.SendOnce(ctx, acc.ID)
			if err != nil && !errors.Is(err, context.Canceled) {
				s.logf("send %d: %v", acc.ID, err)
			}
			if sent {
				sentSomething = true
				wait := time.Duration(acc.MinIntervalSeconds) * time.Second
				if wait < 20*time.Second {
					wait = 20 * time.Second
				}
				select {
				case <-ctx.Done():
					return
				case <-time.After(wait + s.Jitter()):
				}
				break
			}
		}
		if sentSomething {
			continue
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(idle):
		}
	}
}

func (s *Sender) logf(format string, args ...any) {
	if s.Log != nil {
		s.Log.Printf(format, args...)
	}
}
