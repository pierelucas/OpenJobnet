package store

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

type SenderIdentity struct {
	Name   string
	Street string
	Zip    string
	City   string
	Phone  string
	Email  string
	Place  string
}

func (s SenderIdentity) Complete() bool {
	return s.Name != "" && s.Street != "" && s.Zip != "" && s.City != "" && s.Email != "" && s.Place != ""
}

type CV struct {
	ID               int64
	Name             string
	OriginalPath     string
	OriginalSHA256   string
	StructuredJSON   string
	AttachmentSource string
	UpdatedAt        string
}

type Rule struct {
	ID                   int64
	Name                 string
	Language             string
	MaxChars             int
	Salutation           string
	RequiredSectionsJSON string
}

type Sample struct {
	ID        int64
	Name      string
	BodyText  string
	CreatedAt string
}

func (s *Store) Sender(ctx context.Context) (SenderIdentity, error) {
	var out SenderIdentity
	err := s.db.QueryRowContext(ctx,
		`SELECT name, street, zip, city, COALESCE(phone,''), email, place FROM sender_identity WHERE id = 1`).
		Scan(&out.Name, &out.Street, &out.Zip, &out.City, &out.Phone, &out.Email, &out.Place)
	return out, err
}

func (s *Store) SaveSender(ctx context.Context, in SenderIdentity) error {
	_, err := s.db.ExecContext(ctx,
		`UPDATE sender_identity
		    SET name=?, street=?, zip=?, city=?, phone=?, email=?, place=?
		  WHERE id=1`,
		in.Name, in.Street, in.Zip, in.City, nullString(in.Phone), in.Email, in.Place)
	return err
}

func (s *Store) CreateCV(ctx context.Context, name, originalPath, sha, updatedAt string) (int64, error) {
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO cv_documents (name, original_path, original_sha256, attachment_source, updated_at)
		 VALUES (?, ?, ?, 'original', ?)`, name, originalPath, sha, updatedAt)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) CV(ctx context.Context, id int64) (CV, error) {
	var out CV
	err := s.db.QueryRowContext(ctx,
		`SELECT id, name, COALESCE(original_path,''), COALESCE(original_sha256,''),
		        COALESCE(structured_json,''), attachment_source, updated_at
		   FROM cv_documents WHERE id = ?`, id).
		Scan(&out.ID, &out.Name, &out.OriginalPath, &out.OriginalSHA256, &out.StructuredJSON, &out.AttachmentSource, &out.UpdatedAt)
	if errors.Is(err, sql.ErrNoRows) {
		return out, ErrNotFound
	}
	return out, err
}

func (s *Store) CVs(ctx context.Context) ([]CV, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, COALESCE(original_path,''), COALESCE(original_sha256,''),
		        COALESCE(structured_json,''), attachment_source, updated_at
		   FROM cv_documents ORDER BY id DESC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []CV
	for rows.Next() {
		var c CV
		if err := rows.Scan(&c.ID, &c.Name, &c.OriginalPath, &c.OriginalSHA256, &c.StructuredJSON, &c.AttachmentSource, &c.UpdatedAt); err != nil {
			return nil, err
		}
		out = append(out, c)
	}
	return out, rows.Err()
}

func (s *Store) UpdateCV(ctx context.Context, id int64, structured, source, updatedAt string) error {
	res, err := s.db.ExecContext(ctx,
		`UPDATE cv_documents SET structured_json=?, attachment_source=?, updated_at=? WHERE id=?`,
		structured, source, updatedAt, id)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *Store) SetActiveCV(ctx context.Context, id int64) error {
	return s.SetSetting(ctx, "active_cv_id", fmt.Sprint(id))
}

func (s *Store) ActiveCV(ctx context.Context) (int64, bool, error) {
	v, ok, err := s.Setting(ctx, "active_cv_id")
	if err != nil || !ok || v == "" {
		return 0, false, err
	}
	var id int64
	if _, err := fmt.Sscan(v, &id); err != nil {
		return 0, false, nil
	}
	return id, true, nil
}

func (s *Store) Templates(ctx context.Context) ([]map[string]string, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT id, name FROM letter_templates ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []map[string]string
	for rows.Next() {
		var id, name string
		if err := rows.Scan(&id, &name); err != nil {
			return nil, err
		}
		out = append(out, map[string]string{"id": id, "name": name})
	}
	return out, rows.Err()
}

func (s *Store) CreateRule(ctx context.Context, r Rule) (int64, error) {
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO letter_rules (name, language, max_chars, salutation, required_sections_json, forbid_invented_facts)
		 VALUES (?, ?, ?, ?, ?, 1)`,
		r.Name, r.Language, r.MaxChars, r.Salutation, r.RequiredSectionsJSON)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) Rules(ctx context.Context) ([]Rule, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, language, max_chars, salutation, required_sections_json FROM letter_rules ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Rule
	for rows.Next() {
		var r Rule
		if err := rows.Scan(&r.ID, &r.Name, &r.Language, &r.MaxChars, &r.Salutation, &r.RequiredSectionsJSON); err != nil {
			return nil, err
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

func (s *Store) DeleteRule(ctx context.Context, id int64) error {
	if id == 1 {
		return ErrConflict
	}
	_, err := s.db.ExecContext(ctx, `DELETE FROM letter_rules WHERE id = ?`, id)
	return err
}

func (s *Store) CreateSample(ctx context.Context, name, body, createdAt string) (int64, error) {
	res, err := s.db.ExecContext(ctx,
		`INSERT INTO letter_samples (name, body_text, created_at) VALUES (?, ?, ?)`, name, body, createdAt)
	if err != nil {
		return 0, err
	}
	return res.LastInsertId()
}

func (s *Store) Samples(ctx context.Context) ([]Sample, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, body_text, created_at FROM letter_samples ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Sample
	for rows.Next() {
		var x Sample
		if err := rows.Scan(&x.ID, &x.Name, &x.BodyText, &x.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, x)
	}
	return out, rows.Err()
}

func (s *Store) DeleteSample(ctx context.Context, id int64) error {
	_, err := s.db.ExecContext(ctx, `DELETE FROM letter_samples WHERE id = ?`, id)
	return err
}

func (s *Store) PortalList(ctx context.Context) ([]map[string]any, error) {
	rows, err := s.db.QueryContext(ctx,
		`SELECT id, name, can_search, can_email, needs_login, enabled FROM portals ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []map[string]any
	for rows.Next() {
		var id, name string
		var search, email, login, enabled int
		if err := rows.Scan(&id, &name, &search, &email, &login, &enabled); err != nil {
			return nil, err
		}
		out = append(out, map[string]any{
			"id": id, "name": name,
			"can_search": search == 1, "can_email": email == 1,
			"needs_login": login == 1, "enabled": enabled == 1,
		})
	}
	return out, rows.Err()
}
