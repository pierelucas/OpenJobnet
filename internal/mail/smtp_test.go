package mail

import (
	"bytes"
	"context"
	"io"
	"net"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	smtp "github.com/emersion/go-smtp"
)

type captureBackend struct {
	mu   sync.Mutex
	data []byte
}

func (b *captureBackend) NewSession(c *smtp.Conn) (smtp.Session, error) {
	return &captureSession{backend: b}, nil
}

func (b *captureBackend) message() string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return string(b.data)
}

type captureSession struct {
	backend *captureBackend
	from    string
	to      []string
}

func (s *captureSession) Mail(from string, opts *smtp.MailOptions) error { s.from = from; return nil }
func (s *captureSession) Rcpt(to string, opts *smtp.RcptOptions) error {
	s.to = append(s.to, to)
	return nil
}
func (s *captureSession) Data(r io.Reader) error {
	b, err := io.ReadAll(r)
	if err != nil {
		return err
	}
	s.backend.mu.Lock()
	s.backend.data = b
	s.backend.mu.Unlock()
	return nil
}
func (s *captureSession) Reset()        {}
func (s *captureSession) Logout() error { return nil }

func TestSmtpSenderDeliversTwoAttachments(t *testing.T) {
	backend := &captureBackend{}
	srv := smtp.NewServer(backend)
	srv.Domain = "localhost"
	srv.AllowInsecureAuth = true
	srv.ReadTimeout = 10 * time.Second
	srv.WriteTimeout = 10 * time.Second

	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go srv.Serve(ln)
	defer srv.Close()

	dir := t.TempDir()
	var attachments []Attachment
	for _, name := range []string{"Anschreiben.pdf", "Lebenslauf.pdf"} {
		p := filepath.Join(dir, name)
		if err := os.WriteFile(p, []byte("%PDF-1.7\n"+name), 0o600); err != nil {
			t.Fatal(err)
		}
		attachments = append(attachments, Attachment{Name: name, Path: p})
	}

	sender := &SmtpSender{
		Host:  "127.0.0.1",
		Port:  ln.Addr().(*net.TCPAddr).Port,
		From:  "ich@example.com",
		NoTLS: true,
	}
	id, err := sender.Send(context.Background(), Outbound{
		To:          "hr@example.com",
		Subject:     "Bewerbung",
		Text:        "Siehe Anhänge.",
		MessageID:   "abc123@example.com",
		Attachments: attachments,
	})
	if err != nil {
		t.Fatal(err)
	}
	if id != "abc123@example.com" {
		t.Fatalf("id = %q", id)
	}

	msg := backend.message()
	for _, want := range []string{"Anschreiben.pdf", "Lebenslauf.pdf", "abc123@example.com", "Bewerbung"} {
		if !strings.Contains(msg, want) {
			t.Fatalf("message missing %q", want)
		}
	}
	if bytes.Count([]byte(msg), []byte("application/pdf")) != 2 {
		t.Fatalf("expected two PDF parts, got %d", bytes.Count([]byte(msg), []byte("application/pdf")))
	}
}
