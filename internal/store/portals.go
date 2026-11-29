package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

// PortalEnabled sagt, ob ein Portal eingeschaltet ist (§4.1). Ein Portal ohne
// Zeile gilt als aus.
func (s *Store) PortalEnabled(ctx context.Context, portalID string) (bool, error) {
	var enabled int
	err := s.db.QueryRowContext(ctx, `SELECT enabled FROM portals WHERE id=?`, portalID).Scan(&enabled)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	return enabled == 1, nil
}

// SetPortalEnabled schaltet ein Portal ein oder aus. Ein Wechsel schreibt in
// derselben Transaktion ein Ereignis `portal` (entity_id ist die rowid der
// Portalzeile, reason die Portal-ID). changed=false heißt: war schon so.
func (s *Store) SetPortalEnabled(ctx context.Context, portalID string, enabled bool, actor string) (bool, error) {
	if actor != "user" && actor != "agent" && actor != "daemon" {
		return false, fmt.Errorf("unknown actor %q", actor)
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return false, err
	}
	defer tx.Rollback()
	var rowid int64
	var current int
	err = tx.QueryRowContext(ctx, `SELECT rowid, enabled FROM portals WHERE id=?`, portalID).Scan(&rowid, &current)
	if errors.Is(err, sql.ErrNoRows) {
		return false, ErrNotFound
	}
	if err != nil {
		return false, err
	}
	want := b2i(enabled)
	if current == want {
		return false, nil
	}
	if _, err := tx.ExecContext(ctx, `UPDATE portals SET enabled=? WHERE id=?`, want, portalID); err != nil {
		return false, err
	}
	state := func(v int) string {
		if v == 1 {
			return "enabled"
		}
		return "disabled"
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor, agent_session_id)
		 VALUES (?, 'portal', ?, ?, ?, ?, ?, NULL)`,
		nowUTC(), rowid, state(current), state(want), portalID, actor); err != nil {
		return false, err
	}
	return true, tx.Commit()
}
