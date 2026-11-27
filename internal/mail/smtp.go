package mail

import (
	"context"
	"fmt"
	"time"

	gomail "github.com/wneessen/go-mail"
)

type Attachment struct {
	Name string
	Path string
}

type Outbound struct {
	From        string
	To          string
	Subject     string
	Text        string
	HTML        string
	MessageID   string
	Attachments []Attachment
}

// Sender ist die eine Stelle, an der die Queue einen Anbieter sieht.
type Sender interface {
	Send(ctx context.Context, msg Outbound) (string, error)
}

type SmtpSender struct {
	Host     string
	Port     int
	Username string
	Password string
	From     string
	NoTLS    bool
}

func (s *SmtpSender) Send(ctx context.Context, msg Outbound) (string, error) {
	if msg.From == "" {
		msg.From = s.From
	}
	if msg.To == "" {
		return "", fmt.Errorf("recipient missing")
	}
	if msg.MessageID == "" {
		return "", fmt.Errorf("message id missing")
	}

	opts := []gomail.Option{
		gomail.WithPort(s.Port),
		gomail.WithTimeout(30 * time.Second),
	}
	if s.Username != "" {
		opts = append(opts,
			gomail.WithSMTPAuth(gomail.SMTPAuthPlain),
			gomail.WithUsername(s.Username),
			gomail.WithPassword(s.Password),
		)
	}
	if s.NoTLS {
		opts = append(opts, gomail.WithTLSPolicy(gomail.NoTLS))
	} else {
		opts = append(opts, gomail.WithTLSPolicy(gomail.TLSOpportunistic))
	}

	client, err := gomail.NewClient(s.Host, opts...)
	if err != nil {
		return "", err
	}

	m := gomail.NewMsg()
	if err := m.From(msg.From); err != nil {
		return "", err
	}
	if err := m.To(msg.To); err != nil {
		return "", err
	}
	m.Subject(msg.Subject)
	m.SetGenHeader(gomail.Header("Message-ID"), "<"+msg.MessageID+">")
	m.SetBodyString(gomail.TypeTextPlain, msg.Text)
	if msg.HTML != "" {
		m.AddAlternativeString(gomail.TypeTextHTML, msg.HTML)
	}
	for _, a := range msg.Attachments {
		m.AttachFile(a.Path, gomail.WithFileName(a.Name))
	}

	if err := client.DialAndSendWithContext(ctx, m); err != nil {
		return "", err
	}
	// SMTP liefert keine Provider-Id. Die selbst gesetzte Message-Id ist die
	// Kennung, die auch der IMAP-Poller später wiederfindet.
	return msg.MessageID, nil
}
