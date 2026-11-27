package queue

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"sync"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/mail"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type fakeSender struct {
	started chan struct{}
	release chan struct{}
	err     error
	once    sync.Once

	mu  sync.Mutex
	msg mail.Outbound
}

func (f *fakeSender) Send(ctx context.Context, msg mail.Outbound) (string, error) {
	f.mu.Lock()
	f.msg = msg
	f.mu.Unlock()
	f.once.Do(func() { close(f.started) })
	if f.release != nil {
		<-f.release
	}
	if f.err != nil {
		return "", f.err
	}
	return msg.MessageID, nil
}

func (f *fakeSender) Message() mail.Outbound {
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.msg
}

func setup(t *testing.T, cap int) (*store.Store, *store.Account, int64, string) {
	t.Helper()
	ctx := context.Background()
	dir := t.TempDir()
	st, err := store.Open(ctx, filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })

	secretPath := filepath.Join(dir, "secrets.json")
	if err := secret.Ensure(secretPath); err != nil {
		t.Fatal(err)
	}

	accID, err := st.CreateAccount(ctx, store.Account{
		Label: "Test", Host: "127.0.0.1", Port: 2525, Username: "u",
		FromAddress: "ich@example.com", MailboxType: "own_domain",
		DailyCap: cap, MinIntervalSeconds: 20,
	})
	if err != nil {
		t.Fatal(err)
	}
	acc, err := st.Account(ctx, accID)
	if err != nil {
		t.Fatal(err)
	}

	jobID, err := st.InsertJob(ctx, store.Job{
		PortalID: "arbeitsagentur", ExternalID: "j1", Title: "Titel", Company: "Firma",
		Status: "ready", Channel: "email",
	})
	if err != nil {
		t.Fatal(err)
	}
	if err := st.AddContact(ctx, jobID, "email", "hr@example.com", "api", true); err != nil {
		t.Fatal(err)
	}
	appID, err := st.CreateApplication(ctx, store.Application{
		JobID: jobID, Channel: "email", Status: "drafted",
		ToEmail: "hr@example.com", Subject: "Betreff", BodyText: "Text",
	})
	if err != nil {
		t.Fatal(err)
	}
	for _, kind := range []string{"anschreiben_pdf", "lebenslauf_pdf"} {
		p := filepath.Join(dir, kind+".pdf")
		if err := os.WriteFile(p, []byte("%PDF-1.7\n"), 0o600); err != nil {
			t.Fatal(err)
		}
		if err := st.AddArtifact(ctx, appID, kind, p, 8, "x"); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := st.EnqueueJob(ctx, jobID, accID, time.Now()); err != nil {
		t.Fatal(err)
	}
	return st, &acc, appID, secretPath
}

func TestSendOnceIsSingleFlightAndSendsTwoAttachments(t *testing.T) {
	st, acc, appID, secretPath := setup(t, 10)
	fake := &fakeSender{started: make(chan struct{}), release: make(chan struct{})}
	s := New(st, secretPath, func(store.Account, string) mail.Sender { return fake })
	s.Now = time.Now
	s.Jitter = func() time.Duration { return 0 }

	done := make(chan error, 1)
	go func() {
		_, err := s.SendOnce(context.Background(), acc.ID)
		done <- err
	}()
	select {
	case <-fake.started:
	case <-time.After(5 * time.Second):
		t.Fatal("first send did not start")
	}

	second := make(chan bool, 1)
	go func() {
		sent, _ := s.SendOnce(context.Background(), acc.ID)
		second <- sent
	}()
	select {
	case <-second:
		t.Fatal("second send overlapped")
	case <-time.After(200 * time.Millisecond):
	}

	close(fake.release)
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	if sent := <-second; sent {
		t.Fatal("second call should find no work")
	}

	msg := fake.Message()
	if len(msg.Attachments) != 2 || msg.Attachments[0].Name != "Anschreiben.pdf" || msg.Attachments[1].Name != "Lebenslauf.pdf" {
		t.Fatalf("attachments = %+v", msg.Attachments)
	}
	if msg.MessageID == "" || msg.Subject != "Betreff" {
		t.Fatalf("message = %+v", msg)
	}

	app, err := st.Application(context.Background(), appID)
	if err != nil {
		t.Fatal(err)
	}
	if app.Status != "sent" {
		t.Fatalf("status = %s", app.Status)
	}
}

func TestSendFailureMarksFailed(t *testing.T) {
	st, acc, appID, secretPath := setup(t, 10)
	fake := &fakeSender{started: make(chan struct{}), release: make(chan struct{})}
	close(fake.release)
	fake.err = errors.New("550 rejected")
	s := New(st, secretPath, func(store.Account, string) mail.Sender { return fake })
	s.Now = time.Now
	s.Jitter = func() time.Duration { return 0 }

	sent, err := s.SendOnce(context.Background(), acc.ID)
	if !sent || err == nil {
		t.Fatalf("sent=%t err=%v", sent, err)
	}
	app, err := st.Application(context.Background(), appID)
	if err != nil {
		t.Fatal(err)
	}
	if app.Status != "failed" || app.Error == "" {
		t.Fatalf("status = %s error=%q", app.Status, app.Error)
	}
	hit, _ := st.DedupHit(context.Background(), "arbeitsagentur", "j1", "hr@example.com", 90, time.Now())
	if hit {
		t.Fatal("failed must not dedup")
	}
}
