package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"os"
	"strings"

	_ "modernc.org/sqlite"
)

var ErrClosed = errors.New("store closed")

// Store ist der einzige Schreiber der Anwendung. Die Verbindung wird nicht
// nach außen gereicht; Aufrufer benutzen die Methoden dieses Pakets.
type Store struct {
	db *sql.DB
}

func Open(ctx context.Context, path string) (*Store, error) {
	db, err := sql.Open("sqlite", path)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	db.SetMaxIdleConns(1)

	for _, pragma := range []string{
		"PRAGMA journal_mode=WAL",
		"PRAGMA busy_timeout=5000",
		"PRAGMA foreign_keys=ON",
	} {
		if _, err := db.ExecContext(ctx, pragma); err != nil {
			db.Close()
			return nil, fmt.Errorf("%s: %w", pragma, err)
		}
	}

	s := &Store{db: db}
	if err := s.migrate(ctx); err != nil {
		db.Close()
		return nil, err
	}
	return s, nil
}

func (s *Store) Close() error {
	if s == nil || s.db == nil {
		return nil
	}
	return s.db.Close()
}

func (s *Store) Ping(ctx context.Context) error {
	if s == nil || s.db == nil {
		return ErrClosed
	}
	return s.db.PingContext(ctx)
}

func (s *Store) migrate(ctx context.Context) error {
	if _, err := s.db.ExecContext(ctx, schemaSQL); err != nil {
		return fmt.Errorf("schema: %w", err)
	}
	if err := s.migrateColumns(ctx); err != nil {
		return fmt.Errorf("migrate: %w", err)
	}
	_, err := s.db.ExecContext(ctx, seedSQL)
	if err != nil {
		return fmt.Errorf("seed: %w", err)
	}
	return nil
}

// transitionTables erlaubt nur die drei Aggregate, deren Status über
// Transition laufen darf.
var transitionTables = map[string]string{
	"job":         "jobs",
	"application": "applications",
	"run":         "runs",
}

// Transition wechselt einen Status und schreibt das Ereignis in derselben
// Transaktion. from leer bedeutet: jeder aktuelle Status ist erlaubt.
func (s *Store) Transition(ctx context.Context, entity string, id int64, from, to, reason, actor, sessionID string) error {
	table, ok := transitionTables[entity]
	if !ok {
		return fmt.Errorf("unknown entity %q", entity)
	}
	if actor != "user" && actor != "agent" && actor != "daemon" {
		return fmt.Errorf("unknown actor %q", actor)
	}

	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()

	var current string
	query := fmt.Sprintf("SELECT status FROM %s WHERE id = ?", table)
	if err := tx.QueryRowContext(ctx, query, id).Scan(&current); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	if from != "" && current != from {
		return fmt.Errorf("%w: %s %d is %q, expected %q", ErrConflict, entity, id, current, from)
	}
	if current == to {
		return fmt.Errorf("%w: already %q", ErrConflict, to)
	}

	update := fmt.Sprintf("UPDATE %s SET status = ? WHERE id = ?", table)
	if _, err := tx.ExecContext(ctx, update, to, id); err != nil {
		return err
	}
	if entity == "run" && to == "stopped" {
		if _, err := tx.ExecContext(ctx, `UPDATE runs SET stopped_at = ? WHERE id = ?`, nowUTC(), id); err != nil {
			return err
		}
	}
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO events (at, entity, entity_id, from_status, to_status, reason, actor, agent_session_id)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		nowUTC(), entity, id, current, to, reason, actor, nullString(sessionID),
	); err != nil {
		return err
	}
	return tx.Commit()
}

func (s *Store) Setting(ctx context.Context, key string) (string, bool, error) {
	var value string
	err := s.db.QueryRowContext(ctx, `SELECT value FROM settings WHERE key = ?`, key).Scan(&value)
	if errors.Is(err, sql.ErrNoRows) {
		return "", false, nil
	}
	if err != nil {
		return "", false, err
	}
	return value, true, nil
}

func (s *Store) SetSetting(ctx context.Context, key, value string) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO settings (key, value) VALUES (?, ?)
		 ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, value)
	return err
}

func (s *Store) Settings(ctx context.Context) (map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT key, value FROM settings ORDER BY key`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make(map[string]string)
	for rows.Next() {
		var key, value string
		if err := rows.Scan(&key, &value); err != nil {
			return nil, err
		}
		out[key] = value
	}
	return out, rows.Err()
}

func (s *Store) Count(ctx context.Context, table string) (int, error) {
	switch table {
	case "jobs", "applications", "runs", "portals", "events":
	default:
		return 0, fmt.Errorf("count: table %q not allowed", table)
	}
	var n int
	err := s.db.QueryRowContext(ctx, "SELECT COUNT(*) FROM "+table).Scan(&n)
	return n, err
}

func (s *Store) Events(ctx context.Context, entity string, id int64) ([]Event, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, at, entity, entity_id, from_status, to_status, COALESCE(reason,''), actor, COALESCE(agent_session_id,'')
		 FROM events WHERE entity = ? AND entity_id = ? ORDER BY id`, entity, id)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []Event
	for rows.Next() {
		var e Event
		if err := rows.Scan(&e.ID, &e.At, &e.Entity, &e.EntityID, &e.FromStatus, &e.ToStatus, &e.Reason, &e.Actor, &e.AgentSessionID); err != nil {
			return nil, err
		}
		out = append(out, e)
	}
	return out, rows.Err()
}

func ensureFileMode(path string, want os.FileMode) error {
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	if info.Mode().Perm() != want {
		return fmt.Errorf("%s has mode %04o, want %04o", path, info.Mode().Perm(), want)
	}
	return nil
}

func nullString(s string) any {
	if strings.TrimSpace(s) == "" {
		return nil
	}
	return s
}
