package store

import (
	"context"
	"strconv"
	"strings"
)

// DailyCount liest einen Tageszähler aus `settings` (Wert „YYYY-MM-DD n“).
// Ein Zähler von einem anderen Tag gilt als 0.
func (s *Store) DailyCount(ctx context.Context, key, day string) (int, error) {
	v, ok, err := s.Setting(ctx, key)
	if err != nil || !ok {
		return 0, err
	}
	d, n, _ := strings.Cut(v, " ")
	if d != day {
		return 0, nil
	}
	c, _ := strconv.Atoi(n)
	return c, nil
}

// IncrementDaily erhöht den Tageszähler atomar und liefert den neuen Wert.
func (s *Store) IncrementDaily(ctx context.Context, key, day string) (int, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var v string
	_ = tx.QueryRowContext(ctx, `SELECT value FROM settings WHERE key=?`, key).Scan(&v)
	n := 0
	if d, c, _ := strings.Cut(v, " "); d == day {
		n, _ = strconv.Atoi(c)
	}
	n++
	if _, err := tx.ExecContext(ctx,
		`INSERT INTO settings (key, value) VALUES (?, ?)
		 ON CONFLICT(key) DO UPDATE SET value = excluded.value`, key, day+" "+strconv.Itoa(n)); err != nil {
		return 0, err
	}
	return n, tx.Commit()
}
