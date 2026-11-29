package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
)

// NewContact ist eine extrahierte Adresse für SaveEnrichment.
type NewContact struct {
	Kind          string
	Value         string
	Source        string
	IsApplication bool
}

// SaveEnrichment schreibt Detail-JSON, einen ATS-Link (nur wenn noch keiner
// da ist) und neue Kontakte in einer Transaktion. Eine Stelle hat höchstens
// eine Bewerbungsadresse: ist schon eine markiert, wird keine zweite gesetzt.
// Vorhandene Kontakte werden nicht doppelt angelegt.
func (s *Store) SaveEnrichment(ctx context.Context, jobID int64, detailJSON, externalURL string, contacts []NewContact) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()

	now := nowUTC()
	res, err := tx.ExecContext(ctx,
		`UPDATE jobs SET detail_json = COALESCE(?, detail_json),
		        external_url = CASE WHEN COALESCE(external_url,'') = '' THEN ? ELSE external_url END,
		        enriched_at = ?, updated_at = ?
		  WHERE id = ?`,
		nullString(detailJSON), nullString(externalURL), now, now, jobID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return ErrNotFound
	}

	var haveApp int
	if err := tx.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM contacts WHERE job_id=? AND is_application=1`, jobID).Scan(&haveApp); err != nil {
		return err
	}
	for _, c := range contacts {
		value := strings.TrimSpace(c.Value)
		if value == "" || c.Kind == "" {
			continue
		}
		if c.Source != "api" && c.Source != "page" && c.Source != "eures" {
			return fmt.Errorf("contact source %q", c.Source)
		}
		var existing int64
		var existingApp int
		err := tx.QueryRowContext(ctx,
			`SELECT id, is_application FROM contacts WHERE job_id=? AND kind=? AND lower(value)=lower(?)`,
			jobID, c.Kind, value).Scan(&existing, &existingApp)
		switch {
		case errors.Is(err, sql.ErrNoRows):
			flag := 0
			if c.IsApplication && haveApp == 0 {
				flag = 1
				haveApp = 1
			}
			if _, err := tx.ExecContext(ctx,
				`INSERT INTO contacts (job_id, kind, value, source, is_application) VALUES (?, ?, ?, ?, ?)`,
				jobID, c.Kind, value, c.Source, flag); err != nil {
				return err
			}
		case err != nil:
			return err
		default:
			if c.IsApplication && haveApp == 0 && existingApp == 0 {
				if _, err := tx.ExecContext(ctx,
					`UPDATE contacts SET is_application=1 WHERE id=?`, existing); err != nil {
					return err
				}
				haveApp = 1
			}
		}
	}
	return tx.Commit()
}

// TransitionJob wechselt den Status einer Stelle und setzt den Kanal in
// derselben Transaktion. Das Ereignis wird mitgeschrieben (BUILD: Statuswechsel
// nur über Transition).
func (s *Store) TransitionJob(ctx context.Context, id int64, from, to, channel, reason, actor, sessionID string) error {
	if actor != "user" && actor != "agent" && actor != "daemon" {
		return fmt.Errorf("unknown actor %q", actor)
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var current string
	if err := tx.QueryRowContext(ctx, `SELECT status FROM jobs WHERE id=?`, id).Scan(&current); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	if from != "" && current != from {
		return fmt.Errorf("%w: job %d is %q, expected %q", ErrConflict, id, current, from)
	}
	if current == to {
		return fmt.Errorf("%w: already %q", ErrConflict, to)
	}
	if _, err := tx.ExecContext(ctx,
		`UPDATE jobs SET status=?, channel=?, updated_at=? WHERE id=?`,
		to, nullString(channel), nowUTC(), id); err != nil {
		return err
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor, agent_session_id)
		 VALUES (?, 'job', ?, ?, ?, ?, ?, ?)`,
		nowUTC(), id, current, to, reason, actor, nullString(sessionID)); err != nil {
		return err
	}
	return tx.Commit()
}

// JobsByStatus liefert Stellen eines Portals in einem Status, älteste zuerst.
func (s *Store) JobsByStatus(ctx context.Context, portalID, status string, limit int) ([]Job, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	rows, err := s.db.QueryContext(ctx,
		`SELECT id FROM jobs WHERE portal_id=? AND status=? ORDER BY id LIMIT ?`, portalID, status, limit)
	if err != nil {
		return nil, err
	}
	var ids []int64
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return nil, err
		}
		ids = append(ids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	out := make([]Job, 0, len(ids))
	for _, id := range ids {
		j, err := s.Job(ctx, id)
		if err != nil {
			return nil, err
		}
		out = append(out, j)
	}
	return out, nil
}

// SyncPortals schreibt das Code-Register in `portals` (§4.1). `enabled`
// bleibt die Wahl des Nutzers.
func (s *Store) SyncPortals(ctx context.Context, portals []PortalInfo) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	for _, p := range portals {
		if _, err := tx.ExecContext(ctx,
			`INSERT INTO portals (id, name, can_search, can_email, needs_login, enabled)
			 VALUES (?, ?, ?, ?, ?, 1)
			 ON CONFLICT(id) DO UPDATE SET name=excluded.name, can_search=excluded.can_search,
			   can_email=excluded.can_email, needs_login=excluded.needs_login`,
			p.ID, p.Name, b2i(p.CanSearch), b2i(p.CanEmail), b2i(p.NeedsLogin)); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// PortalInfo ist eine Registerzeile ohne Abhängigkeit auf internal/source.
type PortalInfo struct {
	ID         string
	Name       string
	CanSearch  bool
	CanEmail   bool
	NeedsLogin bool
}

func b2i(b bool) int {
	if b {
		return 1
	}
	return 0
}
