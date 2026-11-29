package store

import (
	"context"
	"fmt"
)

// columnMigrations ergänzt Spalten in bestehenden Datenbanken. schema.sql
// legt nur fehlende Tabellen an; neue Spalten kommen hierher. Jede Zeile ist
// idempotent: vorhandene Spalten werden übersprungen.
var columnMigrations = []struct {
	table, column, decl string
}{
	// JSON-Detail der Quelle, getrennt von raw_json (Suchtreffer, §4.3).
	{"jobs", "detail_json", "TEXT"},
	{"jobs", "enriched_at", "TEXT"},
}

func (s *Store) migrateColumns(ctx context.Context) error {
	for _, m := range columnMigrations {
		ok, err := s.hasColumn(ctx, m.table, m.column)
		if err != nil {
			return err
		}
		if ok {
			continue
		}
		// Tabellen- und Spaltennamen stammen nur aus der Liste oben.
		stmt := fmt.Sprintf("ALTER TABLE %s ADD COLUMN %s %s", m.table, m.column, m.decl)
		if _, err := s.db.ExecContext(ctx, stmt); err != nil {
			return fmt.Errorf("%s.%s: %w", m.table, m.column, err)
		}
	}
	return nil
}

func (s *Store) hasColumn(ctx context.Context, table, column string) (bool, error) {
	rows, err := s.db.QueryContext(ctx, fmt.Sprintf("PRAGMA table_info(%s)", table))
	if err != nil {
		return false, err
	}
	defer rows.Close()
	for rows.Next() {
		var (
			cid     int
			name    string
			typ     string
			notnull int
			dflt    any
			pk      int
		)
		if err := rows.Scan(&cid, &name, &typ, &notnull, &dflt, &pk); err != nil {
			return false, err
		}
		if name == column {
			return true, nil
		}
	}
	return false, rows.Err()
}
