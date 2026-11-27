package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

type ApplicationRow struct {
	Application
	PortalID      string
	ExternalID    string
	Title         string
	Company       string
	SMTPAccountID int64
	QueuedAt      string
	SentAt        string
	ManualResend  bool
}

func (s *Store) Artifacts(ctx context.Context, applicationID int64) ([]Artifact, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT kind, path, bytes, sha256 FROM artifacts WHERE application_id=? ORDER BY kind`, applicationID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Artifact
	for rows.Next() {
		var a Artifact
		if err := rows.Scan(&a.Kind, &a.Path, &a.Bytes, &a.SHA256); err != nil {
			return nil, err
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (s *Store) Applications(ctx context.Context, status string) ([]ApplicationRow, error) {
	query := `SELECT a.id, a.job_id, a.attempt, a.channel, a.status, COALESCE(a.to_email,''),
	                 COALESCE(a.subject,''), COALESCE(a.error,''), COALESCE(a.sent_at,''), COALESCE(a.queued_at,''),
	                 COALESCE(a.smtp_account_id,0), a.manual_resend,
	                 j.portal_id, j.external_id, COALESCE(j.title,''), COALESCE(j.company,'')
	            FROM applications a JOIN jobs j ON j.id = a.job_id`
	var args []any
	if status != "" {
		query += ` WHERE a.status = ?`
		args = append(args, status)
	}
	query += ` ORDER BY a.id DESC LIMIT 500`

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []ApplicationRow
	for rows.Next() {
		var r ApplicationRow
		var manual int
		if err := rows.Scan(&r.ID, &r.JobID, &r.Attempt, &r.Channel, &r.Status, &r.ToEmail,
			&r.Subject, &r.Error, &r.SentAt, &r.QueuedAt, &r.SMTPAccountID, &manual,
			&r.PortalID, &r.ExternalID, &r.Title, &r.Company); err != nil {
			return nil, err
		}
		r.ManualResend = manual == 1
		out = append(out, r)
	}
	return out, rows.Err()
}

func (s *Store) SetApplicationBody(ctx context.Context, id int64, html, text string) error {
	_, err := s.db.ExecContext(ctx,
		`UPDATE applications SET body_html=?, body_text=?, updated_at=? WHERE id=?`,
		html, text, time.Now().UTC().Format(time.RFC3339), id)
	return err
}

func (s *Store) Unqueue(ctx context.Context, id int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := tx.ExecContext(ctx,
		`UPDATE applications SET status='drafted', smtp_account_id=NULL, queued_at=NULL, updated_at=?
		  WHERE id=? AND status='queued'`, now, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return ErrConflict
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'queued', 'drafted', 'unqueued', 'agent')`, now, id); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) MaxAttempt(ctx context.Context, jobID int64) (int, error) {
	var n sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT MAX(attempt) FROM applications WHERE job_id=?`, jobID).Scan(&n)
	if err != nil {
		return 0, err
	}
	return int(n.Int64), nil
}

func (s *Store) DeleteApplication(ctx context.Context, id int64) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM applications WHERE id=? AND status='queued'`, id)
	return err
}

func (s *Store) MarkBouncedByMessageID(ctx context.Context, messageID, diagnostic string, now time.Time) (bool, error) {
	messageID = trimBrackets(messageID)
	var id int64
	err := s.db.QueryRowContext(ctx,
		`SELECT id FROM applications WHERE message_id=? AND status='sent'`, messageID).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	nowStr := now.UTC().Format(time.RFC3339)
	if _, err := tx.ExecContext(ctx,
		`UPDATE applications SET status='bounced', error=?, updated_at=? WHERE id=? AND status='sent'`,
		diagnostic, nowStr, id); err != nil {
		return false, err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor)
		 VALUES (?, 'application', ?, 'sent', 'bounced', ?, 'daemon')`,
		nowStr, id, diagnostic); err != nil {
		return false, err
	}
	return true, tx.Commit()
}

func trimBrackets(s string) string {
	if len(s) >= 2 && s[0] == '<' && s[len(s)-1] == '>' {
		return s[1 : len(s)-1]
	}
	return s
}
