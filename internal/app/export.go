package app

import (
	"archive/zip"
	"context"
	"encoding/csv"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/metrics"
)

func (a *App) Storage(ctx context.Context) (map[string]int64, error) {
	out := map[string]int64{}
	for _, item := range []struct {
		key  string
		path string
	}{
		{"db", filepath.Join(a.DataDir, "spamthatjob.db")},
		{"profiles", filepath.Join(a.DataDir, "profiles")},
		{"artifacts", filepath.Join(a.DataDir, "artifacts")},
		{"exports", filepath.Join(a.DataDir, "exports")},
	} {
		size, err := metrics.DirSize(item.path)
		if err != nil {
			size = 0
		}
		out[item.key] = size
	}
	var other int64
	if total, err := metrics.DirSize(a.DataDir); err == nil {
		other = total - out["db"] - out["profiles"] - out["artifacts"] - out["exports"]
		if other < 0 {
			other = 0
		}
	}
	out["other"] = other
	return out, nil
}

// Export schreibt eine ZIP mit CSV und beiden PDFs je Bewerbung.
func (a *App) Export(ctx context.Context, ids []int64) (string, error) {
	if len(ids) == 0 {
		return "", fmt.Errorf("keine Auswahl")
	}
	if err := os.MkdirAll(filepath.Join(a.DataDir, "exports"), 0o700); err != nil {
		return "", err
	}
	name := time.Now().UTC().Format("20060102T150405") + ".zip"
	path := filepath.Join(a.DataDir, "exports", name)
	f, err := os.Create(path)
	if err != nil {
		return "", err
	}
	defer f.Close()

	zw := zip.NewWriter(f)
	csvFile, err := zw.Create("applications.csv")
	if err != nil {
		return "", err
	}
	w := csv.NewWriter(csvFile)
	_ = w.Write([]string{"id", "stelle", "firma", "empfaenger", "status", "versuche", "gesendet", "fehler"})

	for _, id := range ids {
		row, err := a.Store.Application(ctx, id)
		if err != nil {
			continue
		}
		job, _ := a.Store.Job(ctx, row.JobID)
		_ = w.Write([]string{
			strconv.FormatInt(row.ID, 10), job.Title, job.Company, row.ToEmail,
			row.Status, strconv.Itoa(row.Attempt), "", row.Error,
		})
		arts, _ := a.Store.Artifacts(ctx, id)
		for _, art := range arts {
			if err := addFile(zw, fmt.Sprintf("%d/%s", id, filepath.Base(art.Path)), art.Path); err != nil {
				continue
			}
		}
	}
	w.Flush()
	if err := zw.Close(); err != nil {
		return "", err
	}
	return path, nil
}

func addFile(zw *zip.Writer, name, path string) error {
	src, err := os.Open(path)
	if err != nil {
		return err
	}
	defer src.Close()
	dst, err := zw.Create(name)
	if err != nil {
		return err
	}
	_, err = io.Copy(dst, src)
	return err
}
