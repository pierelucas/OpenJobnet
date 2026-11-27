package store

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"time"
)

type Artifact struct {
	Kind   string
	Path   string
	Bytes  int64
	SHA256 string
}

type Claim struct {
	ApplicationID int64
	JobID         int64
	Attempt       int
	To            string
	Subject       string
	BodyText      string
	BodyHTML      string
	TemplateID    string
	MessageID     string
	SMTPAccountID int64
	Artifacts     []Artifact
}

type QueueStatus struct {
	Queued    int
	SentToday int
	Cap       int
}

func DayStartUTC(now time.Time) time.Time {
	y, m, d := now.Date()
	return time.Date(y, m, d, 0, 0, 0, 0, now.Location()).UTC()
}

func (s *Store) CountSentToday(ctx context.Context, accountID int64, now time.Time) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM applications
		  WHERE smtp_account_id = ?
		    AND status IN ('sent','uncertain')
		    AND claimed_at >= ?`,
		accountID, DayStartUTC(now).Format(time.RFC3339)).Scan(&n)
	return n, err
}

func (s *Store) CountQueued(ctx context.Context, accountID int64) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM applications WHERE status='queued' AND smtp_account_id=?`, accountID).Scan(&n)
	return n, err
}

// DedupHit prüft beide Schlüssel innerhalb der Spanne. Kein Fuzzy-Match.
func (s *Store) DedupHit(ctx context.Context, portalID, externalID, recipient string, spanDays int, now time.Time) (bool, error) {
	since := now.Add(-time.Duration(spanDays) * 24 * time.Hour).UTC().Format(time.RFC3339)
	portalRef := portalID + "\n" + externalID
	var n int
	err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM dedup
		  WHERE applied_at >= ?
		    AND ((key_kind='portal_ref' AND key_value=?)
		      OR (key_kind='recipient' AND key_value=?))`,
		since, portalRef, strings.ToLower(strings.TrimSpace(recipient))).Scan(&n)
	return n > 0, err
}

func (s *Store) InsertDedup(ctx context.Context, applicationID int64, portalID, externalID, recipient string, at time.Time) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	ts := at.UTC().Format(time.RFC3339)
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO dedup (key_kind, key_value, applied_at, application_id) VALUES ('portal_ref', ?, ?, ?)`,
		portalID+"\n"+externalID, ts, applicationID); err != nil {
		return err
	}
	if strings.TrimSpace(recipient) != "" {
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO dedup (key_kind, key_value, applied_at, application_id) VALUES ('recipient', ?, ?, ?)`,
			strings.ToLower(strings.TrimSpace(recipient)), ts, applicationID); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// EnqueueJob macht aus einem vorhandenen drafted-Auftrag eine Queue-Zeile.
// Dedup wird hier und noch einmal im Claim geprüft.
func (s *Store) EnqueueJob(ctx context.Context, jobID, accountID int64, now time.Time) (int64, error) {
	var portalID, externalID, channel, status string
	if err := s.db.QueryRowContext(ctx,
		`SELECT portal_id, external_id, COALESCE(channel,''), status FROM jobs WHERE id=?`, jobID).
		Scan(&portalID, &externalID, &channel, &status); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return 0, ErrNotFound
		}
		return 0, err
	}
	if channel != "email" {
		return 0, fmt.Errorf("%w: Kanal ist nicht email", ErrConflict)
	}
	var to string
	if err := s.db.QueryRowContext(ctx,
		`SELECT value FROM contacts WHERE job_id=? AND is_application=1`, jobID).Scan(&to); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return 0, fmt.Errorf("%w: keine Bewerbungsadresse", ErrConflict)
		}
		return 0, err
	}

	span, ok, _ := s.Setting(ctx, "dedup_days")
	days := 90
	if ok && span != "" {
		_, _ = fmt.Sscan(span, &days)
	}
	hit, err := s.DedupHit(ctx, portalID, externalID, to, days, now)
	if err != nil {
		return 0, err
	}
	if hit {
		_ = s.Transition(ctx, "job", jobID, "ready", "blocked", "dedup", "daemon", "")
		return 0, fmt.Errorf("%w: bereits beworben", ErrConflict)
	}

	var appID int64
	err = s.db.QueryRowContext(ctx,
		`SELECT id FROM applications WHERE job_id=? AND status='drafted' ORDER BY attempt DESC LIMIT 1`, jobID).
		Scan(&appID)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, fmt.Errorf("%w: kein Entwurf", ErrConflict)
	}
	if err != nil {
		return 0, err
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx,
		`UPDATE applications
		    SET status='queued', smtp_account_id=?, queued_at=?, updated_at=?
		  WHERE id=? AND status='drafted'`,
		accountID, now.UTC().Format(time.RFC3339), now.UTC().Format(time.RFC3339), appID)
	if err != nil {
		return 0, err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return 0, fmt.Errorf("%w: Entwurf nicht mehr frei", ErrConflict)
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'drafted', 'queued', 'enqueue', 'user')`,
		now.UTC().Format(time.RFC3339), appID); err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return appID, nil
}

func messageIDFor(from string) string {
	domain := "spamthatjob.local"
	if at := strings.LastIndex(from, "@"); at >= 0 && at+1 < len(from) {
		domain = from[at+1:]
	}
	var b [16]byte
	if _, err := rand.Read(b[:]); err != nil {
		return fmt.Sprintf("%d@%s", time.Now().UnixNano(), domain)
	}
	return fmt.Sprintf("%s@%s", hex.EncodeToString(b[:]), domain)
}

// ClaimNext beansprucht genau eine Queue-Zeile. Die Message-Id wird vor dem
// SMTP-Dialog geschrieben, damit ein Absturz nicht zu einem zweiten Versand führt.
func (s *Store) ClaimNext(ctx context.Context, accountID int64, now time.Time) (*Claim, error) {
	account, err := s.Account(ctx, accountID)
	if err != nil {
		return nil, err
	}
	today, err := s.CountSentToday(ctx, accountID, now)
	if err != nil {
		return nil, err
	}
	if today >= account.DailyCap {
		return nil, ErrLimit
	}

	var appID int64
	err = s.db.QueryRowContext(ctx,
		`SELECT id FROM applications
		  WHERE status='queued' AND smtp_account_id=?
		  ORDER BY COALESCE(queued_at,''), id LIMIT 1`, accountID).Scan(&appID)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrNoWork
	}
	if err != nil {
		return nil, err
	}

	msgID := messageIDFor(account.FromAddress)
	nowStr := now.UTC().Format(time.RFC3339)

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx,
		`UPDATE applications
		    SET status='sending', message_id=?, claimed_at=?, updated_at=?
		  WHERE id=? AND status='queued'`,
		msgID, nowStr, nowStr, appID)
	if err != nil {
		return nil, err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return nil, ErrNoWork
	}

	var c Claim
	err = tx.QueryRowContext(ctx,
		`SELECT id, job_id, attempt, COALESCE(to_email,''), COALESCE(subject,''),
		        COALESCE(body_text,''), COALESCE(body_html,''), COALESCE(template_id,''), smtp_account_id
		   FROM applications WHERE id=?`, appID).
		Scan(&c.ApplicationID, &c.JobID, &c.Attempt, &c.To, &c.Subject, &c.BodyText, &c.BodyHTML, &c.TemplateID, &c.SMTPAccountID)
	if err != nil {
		return nil, err
	}
	c.MessageID = msgID

	rows, err := tx.QueryContext(ctx,
		`SELECT kind, path, bytes, sha256 FROM artifacts WHERE application_id=?`, appID)
	if err != nil {
		return nil, err
	}
	for rows.Next() {
		var a Artifact
		if err := rows.Scan(&a.Kind, &a.Path, &a.Bytes, &a.SHA256); err != nil {
			rows.Close()
			return nil, err
		}
		c.Artifacts = append(c.Artifacts, a)
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return nil, err
	}
	rows.Close()

	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'queued', 'sending', 'claim', 'daemon')`,
		nowStr, appID); err != nil {
		return nil, err
	}
	if err := tx.Commit(); err != nil {
		return nil, err
	}
	return &c, nil
}

var (
	ErrNoWork = errors.New("no queued application")
	ErrLimit  = errors.New("daily cap reached")
)

func (s *Store) MarkSent(ctx context.Context, id int64, messageID, providerID string, now time.Time) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	nowStr := now.UTC().Format(time.RFC3339)
	res, err := tx.ExecContext(ctx,
		`UPDATE applications SET status='sent', provider_message_id=?, sent_at=?, updated_at=?, error=NULL
		  WHERE id=? AND status='sending' AND message_id=?`,
		providerID, nowStr, nowStr, id, messageID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return fmt.Errorf("%w: Anwendung nicht im Zustand sending", ErrConflict)
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'sending', 'sent', 'smtp', 'daemon')`,
		nowStr, id); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) MarkFailed(ctx context.Context, id int64, reason string, now time.Time) error {
	return s.finish(ctx, id, "failed", reason, now)
}

func (s *Store) MarkUncertain(ctx context.Context, id int64, reason string, now time.Time) error {
	return s.finish(ctx, id, "uncertain", reason, now)
}

func (s *Store) finish(ctx context.Context, id int64, status, reason string, now time.Time) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	nowStr := now.UTC().Format(time.RFC3339)
	res, err := tx.ExecContext(ctx,
		`UPDATE applications SET status=?, error=?, updated_at=? WHERE id=? AND status='sending'`,
		status, reason, nowStr, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return fmt.Errorf("%w: Anwendung nicht im Zustand sending", ErrConflict)
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'sending', ?, ?, 'daemon')`,
		nowStr, id, status, reason); err != nil {
		return err
	}
	return tx.Commit()
}

// Recover räumt nach einem Prozessverlust auf. Kein zweiter SMTP-Versuch.
func (s *Store) Recover(ctx context.Context, now time.Time) error {
	if _, err := s.db.ExecContext(ctx,
		`UPDATE runs SET status='paused' WHERE status <> 'stopped'`); err != nil {
		return err
	}

	rows, err := s.db.QueryContext(ctx,
		`SELECT a.id, a.job_id, j.portal_id, j.external_id, COALESCE(a.to_email,'')
		   FROM applications a JOIN jobs j ON j.id = a.job_id
		  WHERE a.status='sending'`)
	if err != nil {
		return err
	}
	type stuck struct {
		appID, jobID         int64
		portalID, externalID string
		to                   string
	}
	var list []stuck
	for rows.Next() {
		var x stuck
		if err := rows.Scan(&x.appID, &x.jobID, &x.portalID, &x.externalID, &x.to); err != nil {
			rows.Close()
			return err
		}
		list = append(list, x)
	}
	rows.Close()

	for _, x := range list {
		if err := s.finish(ctx, x.appID, "uncertain", "process_lost", now); err != nil {
			return err
		}
		if err := s.InsertDedup(ctx, x.appID, x.portalID, x.externalID, x.to, now); err != nil {
			return err
		}
	}
	return nil
}

func (s *Store) QueueStatus(ctx context.Context, accountID int64, now time.Time) (QueueStatus, error) {
	account, err := s.Account(ctx, accountID)
	if err != nil {
		return QueueStatus{}, err
	}
	q, err := s.CountQueued(ctx, accountID)
	if err != nil {
		return QueueStatus{}, err
	}
	sent, err := s.CountSentToday(ctx, accountID, now)
	if err != nil {
		return QueueStatus{}, err
	}
	return QueueStatus{Queued: q, SentToday: sent, Cap: account.DailyCap}, nil
}
