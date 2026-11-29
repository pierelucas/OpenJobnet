package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

type Job struct {
	ID          int64
	PortalID    string
	ExternalID  string
	Title       string
	Company     string
	Location    string
	URL         string
	ExternalURL string
	RawJSON     string
	DetailJSON  string
	EnrichedAt  string
	Status      string
	Channel     string
}

type Application struct {
	ID             int64
	JobID          int64
	Attempt        int
	Channel        string
	Status         string
	ToEmail        string
	Subject        string
	BodyText       string
	BodyHTML       string
	TemplateID     string
	RuleID         int64
	SampleID       int64
	CVId           int64
	Error          string
	SMTPAccountID  int64
	QueuedAt       string
	SentAt         string // RFC 3339 UTC aus MarkSent, leer bis zum Versand
	ManualResend   bool
	AgentSessionID string
}

func (s *Store) InsertJob(ctx context.Context, j Job) (int64, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	if j.Status == "" {
		j.Status = "found"
	}
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO jobs (portal_id, external_id, title, company, location, url, external_url, raw_json, status, channel, created_at, updated_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		j.PortalID, j.ExternalID, j.Title, j.Company, j.Location, j.URL, j.ExternalURL,
		j.RawJSON, j.Status, nullString(j.Channel), now, now)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) AddContact(ctx context.Context, jobID int64, kind, value, source string, isApplication bool) error {
	flag := 0
	if isApplication {
		flag = 1
	}
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO contacts (job_id, kind, value, source, is_application) VALUES (?, ?, ?, ?, ?)`,
		jobID, kind, value, source, flag)
	return err
}

func (s *Store) CreateApplication(ctx context.Context, a Application) (int64, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	if a.Attempt == 0 {
		a.Attempt = 1
	}
	manual := 0
	if a.ManualResend {
		manual = 1
	}
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO applications
		 (job_id, attempt, channel, status, to_email, subject, body_text, body_html, template_id, rule_id, sample_id, cv_id,
		  smtp_account_id, queued_at, manual_resend, agent_session_id, created_at, updated_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		a.JobID, a.Attempt, a.Channel, a.Status, nullString(a.ToEmail), a.Subject, a.BodyText, a.BodyHTML,
		nullString(a.TemplateID), nullInt64(a.RuleID), nullInt64(a.SampleID), nullInt64(a.CVId),
		nullInt64(a.SMTPAccountID), nullString(a.QueuedAt), manual, nullString(a.AgentSessionID), now, now)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) AddArtifact(ctx context.Context, applicationID int64, kind, path string, bytes int64, sha string) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO artifacts (application_id, kind, path, bytes, sha256) VALUES (?, ?, ?, ?, ?)`,
		applicationID, kind, path, bytes, sha)
	return err
}

func (s *Store) Application(ctx context.Context, id int64) (Application, error) {
	var a Application
	var manual int
	err := s.db.QueryRowContext(ctx,
		`SELECT id, job_id, attempt, channel, status, COALESCE(to_email,''), COALESCE(subject,''),
		        COALESCE(body_text,''), COALESCE(body_html,''), COALESCE(template_id,''),
		        COALESCE(rule_id,0), COALESCE(sample_id,0), COALESCE(cv_id,0), COALESCE(error,''),
		        COALESCE(smtp_account_id,0), COALESCE(queued_at,''), COALESCE(sent_at,''), manual_resend
		   FROM applications WHERE id = ?`, id).
		Scan(&a.ID, &a.JobID, &a.Attempt, &a.Channel, &a.Status, &a.ToEmail, &a.Subject,
			&a.BodyText, &a.BodyHTML, &a.TemplateID, &a.RuleID, &a.SampleID, &a.CVId, &a.Error,
			&a.SMTPAccountID, &a.QueuedAt, &a.SentAt, &manual)
	a.ManualResend = manual == 1
	return a, err
}

func (s *Store) JobStatus(ctx context.Context, id int64) (string, error) {
	var status string
	err := s.db.QueryRowContext(ctx, `SELECT status FROM jobs WHERE id = ?`, id).Scan(&status)
	return status, err
}

func (s *Store) Job(ctx context.Context, id int64) (Job, error) {
	var j Job
	var channel, raw string
	err := s.db.QueryRowContext(ctx,
		`SELECT id, portal_id, external_id, COALESCE(title,''), COALESCE(company,''), COALESCE(location,''),
		        COALESCE(url,''), COALESCE(external_url,''), COALESCE(raw_json,''), status, COALESCE(channel,''),
		        COALESCE(detail_json,''), COALESCE(enriched_at,'')
		   FROM jobs WHERE id = ?`, id).
		Scan(&j.ID, &j.PortalID, &j.ExternalID, &j.Title, &j.Company, &j.Location,
			&j.URL, &j.ExternalURL, &raw, &j.Status, &channel, &j.DetailJSON, &j.EnrichedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return j, ErrNotFound
	}
	if err != nil {
		return j, err
	}
	j.RawJSON = raw
	j.Channel = channel
	return j, nil
}

func nullInt64(v int64) any {
	if v == 0 {
		return nil
	}
	return v
}
