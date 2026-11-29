package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

// ErrInUse heißt: der Datensatz wird noch referenziert.
var ErrInUse = errors.New("in_use")

// Proxy ist eine Zeile aus `proxies`. Das Passwort steht nur in secrets.json.
type Proxy struct {
	ID       int64
	Name     string
	Server   string
	Username string
}

// BrowserProfile ist eine Zeile aus `browser_profiles` (§4.10). Felder für
// Fingerabdruck, WebGL oder Captcha gibt es absichtlich nicht.
type BrowserProfile struct {
	ID       int64
	Name     string
	Locale   string
	Timezone string
	ProxyID  int64
	Humanize bool
	Dir      string
}

func (s *Store) CreateProxy(ctx context.Context, p Proxy) (int64, error) {
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO proxies (name, server, username) VALUES (?, ?, ?)`,
		p.Name, p.Server, nullString(p.Username))
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) UpdateProxy(ctx context.Context, p Proxy) error {
	res, err := s.db.ExecContext(ctx,
		`UPDATE proxies SET name=?, server=?, username=? WHERE id=?`,
		p.Name, p.Server, nullString(p.Username), p.ID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return ErrNotFound
	}
	return nil
}

// DeleteProxy löscht nur, wenn kein Profil den Proxy benutzt. Ein Proxy
// gehört zu Profilen (§4.11); das Profil muss erst umgestellt werden.
func (s *Store) DeleteProxy(ctx context.Context, id int64) error {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var n int
	if err := tx.QueryRowContext(ctx, `SELECT COUNT(*) FROM browser_profiles WHERE proxy_id=?`, id).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return fmt.Errorf("%w: %d Profil(e) nutzen diesen Proxy", ErrInUse, n)
	}
	res, err := tx.ExecContext(ctx, `DELETE FROM proxies WHERE id=?`, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return ErrNotFound
	}
	return tx.Commit()
}

func (s *Store) Proxy(ctx context.Context, id int64) (Proxy, error) {
	var p Proxy
	err := s.db.QueryRowContext(ctx,
		`SELECT id, name, server, COALESCE(username,'') FROM proxies WHERE id=?`, id).
		Scan(&p.ID, &p.Name, &p.Server, &p.Username)
	if errors.Is(err, sql.ErrNoRows) {
		return p, ErrNotFound
	}
	return p, err
}

func (s *Store) Proxies(ctx context.Context) ([]Proxy, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name, server, COALESCE(username,'') FROM proxies ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Proxy
	for rows.Next() {
		var p Proxy
		if err := rows.Scan(&p.ID, &p.Name, &p.Server, &p.Username); err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

// CreateBrowserProfile legt die Zeile an und setzt `dir` aus der neuen ID in
// derselben Transaktion.
func (s *Store) CreateBrowserProfile(ctx context.Context, p BrowserProfile, dirFor func(id int64) string) (int64, error) {
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	res, err := tx.ExecContext(ctx,
		`INSERT INTO browser_profiles (name, locale, timezone, proxy_id, humanize, dir) VALUES (?, ?, ?, ?, ?, '')`,
		p.Name, p.Locale, p.Timezone, nullInt64(p.ProxyID), b2i(p.Humanize))
	if err != nil {
		return 0, err
	}
	id, err := res.LastInsertId()
	if err != nil {
		return 0, err
	}
	if _, err := tx.ExecContext(ctx, `UPDATE browser_profiles SET dir=? WHERE id=?`, dirFor(id), id); err != nil {
		return 0, err
	}
	return id, tx.Commit()
}

// UpdateBrowserProfile ändert alles außer `dir`.
func (s *Store) UpdateBrowserProfile(ctx context.Context, p BrowserProfile) error {
	res, err := s.db.ExecContext(ctx,
		`UPDATE browser_profiles SET name=?, locale=?, timezone=?, proxy_id=?, humanize=? WHERE id=?`,
		p.Name, p.Locale, p.Timezone, nullInt64(p.ProxyID), b2i(p.Humanize), p.ID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n != 1 {
		return ErrNotFound
	}
	return nil
}

// DeleteBrowserProfile verweigert, solange ein nicht gestoppter Lauf das
// Profil nutzt. Gestoppte Läufe verlieren den Verweis (Historie bleibt).
func (s *Store) DeleteBrowserProfile(ctx context.Context, id int64) (BrowserProfile, error) {
	p, err := s.BrowserProfile(ctx, id)
	if err != nil {
		return p, err
	}
	tx, err := s.db.BeginTx(ctx, nil)
	if err != nil {
		return p, err
	}
	defer tx.Rollback()
	var active int
	if err := tx.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM runs WHERE browser_profile_id=? AND status <> 'stopped'`, id).Scan(&active); err != nil {
		return p, err
	}
	if active > 0 {
		return p, fmt.Errorf("%w: ein laufender Lauf nutzt dieses Profil", ErrInUse)
	}
	if _, err := tx.ExecContext(ctx, `UPDATE runs SET browser_profile_id=NULL WHERE browser_profile_id=?`, id); err != nil {
		return p, err
	}
	if _, err := tx.ExecContext(ctx, `DELETE FROM browser_profiles WHERE id=?`, id); err != nil {
		return p, err
	}
	return p, tx.Commit()
}

func (s *Store) BrowserProfile(ctx context.Context, id int64) (BrowserProfile, error) {
	var p BrowserProfile
	var h int
	err := s.db.QueryRowContext(ctx,
		`SELECT id, name, locale, timezone, COALESCE(proxy_id,0), humanize, dir FROM browser_profiles WHERE id=?`, id).
		Scan(&p.ID, &p.Name, &p.Locale, &p.Timezone, &p.ProxyID, &h, &p.Dir)
	if errors.Is(err, sql.ErrNoRows) {
		return p, ErrNotFound
	}
	p.Humanize = h == 1
	return p, err
}

func (s *Store) BrowserProfiles(ctx context.Context) ([]BrowserProfile, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, locale, timezone, COALESCE(proxy_id,0), humanize, dir FROM browser_profiles ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []BrowserProfile
	for rows.Next() {
		var p BrowserProfile
		var h int
		if err := rows.Scan(&p.ID, &p.Name, &p.Locale, &p.Timezone, &p.ProxyID, &h, &p.Dir); err != nil {
			return nil, err
		}
		p.Humanize = h == 1
		out = append(out, p)
	}
	return out, rows.Err()
}
