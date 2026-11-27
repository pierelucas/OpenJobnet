package store

import (
	"context"
	"time"
)

// InsertDedupForApplication liest Portal, externe Id und Empfänger und
// schreibt beide Sperrschlüssel.
func (s *Store) InsertDedupForApplication(ctx context.Context, applicationID int64, now time.Time) error {
	var portalID, externalID, to string
	err := s.db.QueryRowContext(ctx,
		`SELECT j.portal_id, j.external_id, COALESCE(a.to_email,'')
		   FROM applications a JOIN jobs j ON j.id = a.job_id
		  WHERE a.id = ?`, applicationID).Scan(&portalID, &externalID, &to)
	if err != nil {
		return err
	}
	return s.InsertDedup(ctx, applicationID, portalID, externalID, to, now)
}
