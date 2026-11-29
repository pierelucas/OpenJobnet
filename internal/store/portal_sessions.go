package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

// Zustände einer Portal-Anmeldung je Browser-Profil.
const (
	SessionUnknown  = "unknown"
	SessionLoggedIn = "logged_in"
	SessionExpired  = "expired"
)

type PortalSession struct {
	PortalID         string `json:"portal_id"`
	BrowserProfileID int64  `json:"browser_profile_id"`
	ProfileName      string `json:"profile_name,omitempty"`
	State            string `json:"state"`
	Reason           string `json:"reason,omitempty"`
	CheckedAt        string `json:"checked_at,omitempty"`
	ChangedAt        string `json:"changed_at,omitempty"`
}

func validSessionState(s string) bool {
	return s == SessionUnknown || s == SessionLoggedIn || s == SessionExpired
}

// SetPortalSession schreibt den Zustand und `checked_at`. Ein Wechsel des
// Zustands schreibt in derselben Transaktion ein Ereignis `portal_session`.
// reason ist eine kurze Klasse (z. B. `redirect`, `http_401`, `dom`), nie
// Seiteninhalt.
func (s *Store) SetPortalSession(ctx context.Context, portalID string, profileID int64, state, reason, actor string) (bool, error) {
	if !validSessionState(state) {
		return false, fmt.Errorf("unknown session state %q", state)
	}
	if actor != "user" && actor != "agent" && actor != "daemon" {
		return false, fmt.Errorf("unknown actor %q", actor)
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	var id int64
	var current string
	err = tx.QueryRowContext(ctx,
		`SELECT id, state FROM portal_sessions WHERE portal_id=? AND browser_profile_id=?`, portalID, profileID).
		Scan(&id, &current)
	now := nowUTC()
	switch {
	case errors.Is(err, sql.ErrNoRows):
		res, err := tx.ExecContext(ctx,
			`INSERT INTO portal_sessions (portal_id, browser_profile_id, state, reason, checked_at, changed_at)
			 VALUES (?, ?, ?, ?, ?, ?)`, portalID, profileID, state, nullString(reason), now, now)
		if err != nil {
			return false, err
		}
		if id, err = res.LastInsertId(); err != nil {
			return false, err
		}
		current = SessionUnknown
	case err != nil:
		return false, err
	default:
		if current == state {
			_, err := tx.ExecContext(ctx, `UPDATE portal_sessions SET checked_at=?, reason=? WHERE id=?`, now, nullString(reason), id)
			if err != nil {
				return false, err
			}
			return false, tx.Commit()
		}
		if _, err := tx.ExecContext(ctx,
			`UPDATE portal_sessions SET state=?, reason=?, checked_at=?, changed_at=? WHERE id=?`,
			state, nullString(reason), now, now, id); err != nil {
			return false, err
		}
	}
	changed := current != state
	if changed {
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor, agent_session_id)
			 VALUES (?, 'portal_session', ?, ?, ?, ?, ?, NULL)`,
			now, id, current, state, nullString(reason), actor); err != nil {
			return false, err
		}
	}
	return changed, tx.Commit()
}

// PortalSession liefert den Zustand; ohne Zeile `unknown`.
func (s *Store) PortalSession(ctx context.Context, portalID string, profileID int64) (PortalSession, error) {
	out := PortalSession{PortalID: portalID, BrowserProfileID: profileID, State: SessionUnknown}
	var reason, checked, changed sql.NullString
	err := s.db.QueryRowContext(ctx,
		`SELECT state, reason, checked_at, changed_at FROM portal_sessions WHERE portal_id=? AND browser_profile_id=?`,
		portalID, profileID).Scan(&out.State, &reason, &checked, &changed)
	if errors.Is(err, sql.ErrNoRows) {
		return out, nil
	}
	out.Reason, out.CheckedAt, out.ChangedAt = reason.String, checked.String, changed.String
	return out, err
}

// PortalSessions liefert für jedes gegebene Portal jedes Browser-Profil,
// auch ohne Zeile (dann `unknown`).
func (s *Store) PortalSessions(ctx context.Context, portalIDs []string) ([]PortalSession, error) {
	profiles, err := s.BrowserProfiles(ctx)
	if err != nil {
		return nil, err
	}
	var out []PortalSession
	for _, pid := range portalIDs {
		for _, p := range profiles {
			ps, err := s.PortalSession(ctx, pid, p.ID)
			if err != nil {
				return nil, err
			}
			ps.ProfileName = p.Name
			out = append(out, ps)
		}
	}
	return out, nil
}

// ResetPortalSessions setzt alle Sitzungen eines Profils auf `unknown`
// (Profil zurückgesetzt: Cookies sind weg).
func (s *Store) ResetPortalSessions(ctx context.Context, profileID int64, actor string) error {
	rows, err := s.db.QueryContext(ctx,
		`SELECT portal_id FROM portal_sessions WHERE browser_profile_id=? AND state <> 'unknown'`, profileID)
	if err != nil {
		return err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return err
		}
		ids = append(ids, id)
	}
	rows.Close()
	for _, id := range ids {
		if _, err := s.SetPortalSession(ctx, id, profileID, SessionUnknown, "profile_reset", actor); err != nil {
			return err
		}
	}
	return nil
}

// RunsWaitingForLogin liefert Läufe in `needs_login` für Portal und Profil.
func (s *Store) RunsWaitingForLogin(ctx context.Context, portalID string, profileID int64) ([]int64, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id FROM runs WHERE status='needs_login' AND portal_id=? AND browser_profile_id=? ORDER BY id`,
		portalID, profileID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []int64
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		out = append(out, id)
	}
	return out, rows.Err()
}

// CountRunsWithStatus zählt Läufe in einem Status.
func (s *Store) CountRunsWithStatus(ctx context.Context, status string) (int, error) {
	var n int
	err := s.db.QueryRowContext(ctx, `SELECT COUNT(*) FROM runs WHERE status=?`, status).Scan(&n)
	return n, err
}
