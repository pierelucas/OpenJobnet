package store

import (
	"context"
	"database/sql"
	"errors"
	"time"
)

type SearchProfile struct {
	ID        int64
	PortalID  string
	Name      string
	QueryJSON string
}

type Run struct {
	ID               int64
	PortalID         string
	SearchProfileID  int64
	Mode             string
	Status           string
	SMTPAccountID    int64
	BrowserProfileID int64
	StartedAt        string
}

func (s *Store) CreateSearchProfile(ctx context.Context, portalID, name, queryJSON string) (int64, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO search_profiles (portal_id, name, query_json, created_at, updated_at)
		 VALUES (?, ?, ?, ?, ?)`, portalID, name, queryJSON, now, now)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) SearchProfile(ctx context.Context, id int64) (SearchProfile, error) {
	var p SearchProfile
	err := s.db.QueryRowContext(ctx,
		`SELECT id, portal_id, name, query_json FROM search_profiles WHERE id=?`, id).
		Scan(&p.ID, &p.PortalID, &p.Name, &p.QueryJSON)
	if errors.Is(err, sql.ErrNoRows) {
		return p, ErrNotFound
	}
	return p, err
}

func (s *Store) SearchProfiles(ctx context.Context) ([]SearchProfile, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, portal_id, name, query_json FROM search_profiles ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []SearchProfile
	for rows.Next() {
		var p SearchProfile
		if err := rows.Scan(&p.ID, &p.PortalID, &p.Name, &p.QueryJSON); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

func (s *Store) CreateRun(ctx context.Context, portalID string, profileID int64, mode string, smtpID, browserID int64) (int64, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO runs (portal_id, search_profile_id, mode, status, smtp_account_id, browser_profile_id, started_at)
		 VALUES (?, ?, ?, 'running', ?, ?, ?)`,
		portalID, profileID, mode, nullInt64(smtpID), nullInt64(browserID), now)
	if err != nil {
		if isUniqueError(err) {
			return 0, ErrConflict
		}
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) Run(ctx context.Context, id int64) (Run, error) {
	var r Run
	var smtpID, browserID sql.NullInt64
	err := s.db.QueryRowContext(ctx,
		`SELECT id, portal_id, search_profile_id, mode, status, smtp_account_id, browser_profile_id, started_at
		   FROM runs WHERE id=?`, id).
		Scan(&r.ID, &r.PortalID, &r.SearchProfileID, &r.Mode, &r.Status, &smtpID, &browserID, &r.StartedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return r, ErrNotFound
	}
	if smtpID.Valid {
		r.SMTPAccountID = smtpID.Int64
	}
	if browserID.Valid {
		r.BrowserProfileID = browserID.Int64
	}
	return r, err
}

func (s *Store) ActiveRun(ctx context.Context) (Run, bool, error) {
	var id int64
	err := s.db.QueryRowContext(ctx,
		`SELECT id FROM runs WHERE status <> 'stopped' ORDER BY id DESC LIMIT 1`).Scan(&id)
	if errors.Is(err, sql.ErrNoRows) {
		return Run{}, false, nil
	}
	if err != nil {
		return Run{}, false, err
	}
	r, err := s.Run(ctx, id)
	return r, true, err
}

func isUniqueError(err error) bool {
	if err == nil {
		return false
	}
	msg := err.Error()
	return contains(msg, "UNIQUE constraint failed") || contains(msg, "constraint failed")
}

func contains(s, sub string) bool {
	return len(s) >= len(sub) && (s == sub || len(sub) == 0 || indexOf(s, sub) >= 0)
}

func indexOf(s, sub string) int {
	for i := 0; i+len(sub) <= len(s); i++ {
		if s[i:i+len(sub)] == sub {
			return i
		}
	}
	return -1
}
