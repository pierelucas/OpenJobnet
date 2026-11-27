package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

func (a Account) IMAPUser() string {
	if a.IMAPUsername != "" {
		return a.IMAPUsername
	}
	return a.Username
}

type Account struct {
	ID                 int64
	Label              string
	Host               string
	Port               int
	Username           string
	FromAddress        string
	MailboxType        string
	DailyCap           int
	MinIntervalSeconds int
	IMAPHost           string
	IMAPPort           int
	IMAPUsername       string
}

func (s *Store) CreateAccount(ctx context.Context, a Account) (int64, error) {
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO smtp_accounts
		 (label, host, port, username, from_address, mailbox_type, daily_cap, min_interval_seconds, imap_host, imap_port, imap_username)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		a.Label, a.Host, a.Port, a.Username, a.FromAddress, a.MailboxType,
		a.DailyCap, a.MinIntervalSeconds, nullString(a.IMAPHost), nullInt(a.IMAPPort), nullString(a.IMAPUsername))
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) UpdateAccount(ctx context.Context, a Account) error {
	res, err := s.db.ExecContext(ctx,
		`UPDATE smtp_accounts SET
		 label=?, host=?, port=?, username=?, from_address=?, mailbox_type=?,
		 daily_cap=?, min_interval_seconds=?, imap_host=?, imap_port=?, imap_username=?
		 WHERE id=?`,
		a.Label, a.Host, a.Port, a.Username, a.FromAddress, a.MailboxType,
		a.DailyCap, a.MinIntervalSeconds, nullString(a.IMAPHost), nullInt(a.IMAPPort), nullString(a.IMAPUsername), a.ID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *Store) Account(ctx context.Context, id int64) (Account, error) {
	var a Account
	var imapHost, imapUser sql.NullString
	var imapPort sql.NullInt64
	err := s.db.QueryRowContext(ctx,
		`SELECT id, label, host, port, username, from_address, mailbox_type,
		        daily_cap, min_interval_seconds, imap_host, imap_port, imap_username
		   FROM smtp_accounts WHERE id = ?`, id).
		Scan(&a.ID, &a.Label, &a.Host, &a.Port, &a.Username, &a.FromAddress, &a.MailboxType,
			&a.DailyCap, &a.MinIntervalSeconds, &imapHost, &imapPort, &imapUser)
	if errors.Is(err, sql.ErrNoRows) {
		return a, ErrNotFound
	}
	a.IMAPHost = imapHost.String
	a.IMAPUsername = imapUser.String
	if imapPort.Valid {
		a.IMAPPort = int(imapPort.Int64)
	}
	return a, err
}

func (s *Store) Accounts(ctx context.Context) ([]Account, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, label, host, port, username, from_address, mailbox_type,
		        daily_cap, min_interval_seconds, imap_host, imap_port, imap_username
		   FROM smtp_accounts ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Account
	for rows.Next() {
		var a Account
		var imapHost, imapUser sql.NullString
		var imapPort sql.NullInt64
		if err := rows.Scan(&a.ID, &a.Label, &a.Host, &a.Port, &a.Username, &a.FromAddress, &a.MailboxType,
			&a.DailyCap, &a.MinIntervalSeconds, &imapHost, &imapPort, &imapUser); err != nil {
			return nil, err
		}
		a.IMAPHost = imapHost.String
		a.IMAPUsername = imapUser.String
		if imapPort.Valid {
			a.IMAPPort = int(imapPort.Int64)
		}
		out = append(out, a)
	}
	return out, rows.Err()
}

func (s *Store) DeleteAccount(ctx context.Context, id int64) error {
	var n int
	if err := s.db.QueryRowContext(ctx,
		`SELECT COUNT(*) FROM applications WHERE smtp_account_id = ?`, id).Scan(&n); err != nil {
		return err
	}
	if n > 0 {
		return fmt.Errorf("%w: Konto hat Bewerbungen", ErrConflict)
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM smtp_accounts WHERE id = ?`, id)
	return err
}

func nullInt(v int) any {
	if v == 0 {
		return nil
	}
	return v
}
