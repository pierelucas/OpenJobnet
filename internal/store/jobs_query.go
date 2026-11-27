package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

type Contact struct {
	ID            int64
	Kind          string
	Value         string
	Source        string
	IsApplication bool
}

type JobRow struct {
	ID         int64
	PortalID   string
	ExternalID string
	Title      string
	Company    string
	Location   string
	URL        string
	Status     string
	Channel    string
	CreatedAt  string
}

// UpsertJob legt eine Stelle an oder aktualisiert nur die Rohdaten. Ein
// vorhandener Status wird nicht überschrieben.
func (s *Store) UpsertJob(ctx context.Context, j Job) (int64, bool, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO jobs (portal_id, external_id, title, company, location, url, external_url, raw_json, status, created_at, updated_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'found', ?, ?)
		 ON CONFLICT(portal_id, external_id) DO UPDATE SET
		   raw_json=excluded.raw_json, updated_at=excluded.updated_at`,
		j.PortalID, j.ExternalID, j.Title, j.Company, j.Location, j.URL, j.ExternalURL, j.RawJSON, now, now)
	if err != nil {
		return 0, false, err
	}
	var id int64
	if err := s.db.QueryRowContext(ctx,
		`SELECT id FROM jobs WHERE portal_id=? AND external_id=?`, j.PortalID, j.ExternalID).Scan(&id); err != nil {
		return 0, false, err
	}
	affected, _ := res.RowsAffected()
	return id, affected == 1, nil
}

func (s *Store) Contacts(ctx context.Context, jobID int64) ([]Contact, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, kind, value, source, is_application FROM contacts WHERE job_id=? ORDER BY id`, jobID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Contact
	for rows.Next() {
		var c Contact
		var app int
		if err := rows.Scan(&c.ID, &c.Kind, &c.Value, &c.Source, &app); err != nil {
			return nil, err
		}
		c.IsApplication = app == 1
		out = append(out, c)
	}
	return out, rows.Err()
}

func (s *Store) ApplicationEmail(ctx context.Context, jobID int64) (string, error) {
	var v string
	err := s.db.QueryRowContext(ctx,
		`SELECT value FROM contacts WHERE job_id=? AND kind='email' AND is_application=1 LIMIT 1`, jobID).Scan(&v)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrNotFound
	}
	return v, err
}

func (s *Store) SetJobChannelStatus(ctx context.Context, jobID int64, channel, status string) error {
	_, err := s.db.ExecContext(ctx,
		`UPDATE jobs SET channel=?, status=?, updated_at=? WHERE id=?`,
		nullString(channel), status, time.Now().UTC().Format(time.RFC3339), jobID)
	return err
}

func (s *Store) Jobs(ctx context.Context, status, search string) ([]JobRow, error) {
	query := `SELECT id, portal_id, external_id, COALESCE(title,''), COALESCE(company,''),
	                 COALESCE(location,''), COALESCE(url,''), status, COALESCE(channel,''), created_at
	            FROM jobs`
	var where []string
	var args []any
	if status != "" {
		where = append(where, "status = ?")
		args = append(args, status)
	}
	if search != "" {
		where = append(where, "(title LIKE ? OR company LIKE ?)")
		args = append(args, "%"+search+"%", "%"+search+"%")
	}
	if len(where) > 0 {
		query += " WHERE " + joinAnd(where)
	}
	query += " ORDER BY id DESC LIMIT 500"

	rows, err := s.db.QueryContext(ctx, query, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []JobRow
	for rows.Next() {
		var j JobRow
		if err := rows.Scan(&j.ID, &j.PortalID, &j.ExternalID, &j.Title, &j.Company, &j.Location,
			&j.URL, &j.Status, &j.Channel, &j.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, j)
	}
	return out, rows.Err()
}

func joinAnd(parts []string) string {
	out := ""
	for i, p := range parts {
		if i > 0 {
			out += " AND "
		}
		out += p
	}
	return out
}

// JobsReadyForGenerate liefert Stellen mit E-Mail-Kanal, die noch keinen
// Entwurf haben.
func (s *Store) JobsReadyForGenerate(ctx context.Context, portalID string) ([]JobRow, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT j.id, j.portal_id, j.external_id, COALESCE(j.title,''), COALESCE(j.company,''),
		        COALESCE(j.location,''), COALESCE(j.url,''), j.status, COALESCE(j.channel,''), j.created_at
		   FROM jobs j
		  WHERE j.portal_id = ? AND j.status = 'ready' AND j.channel = 'email'
		    AND NOT EXISTS (SELECT 1 FROM applications a WHERE a.job_id = j.id)
		  ORDER BY j.id LIMIT 50`, portalID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []JobRow
	for rows.Next() {
		var j JobRow
		if err := rows.Scan(&j.ID, &j.PortalID, &j.ExternalID, &j.Title, &j.Company, &j.Location,
			&j.URL, &j.Status, &j.Channel, &j.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, j)
	}
	return out, rows.Err()
}
