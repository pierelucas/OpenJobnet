package app

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/csv"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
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
	f, path, err := createExportFile(filepath.Join(a.DataDir, "exports"), exportNow().UTC())
	if err != nil {
		return "", err
	}
	defer f.Close()

	zw := zip.NewWriter(f)
	// Die CSV entsteht erst im Speicher: zw.Create für die PDFs schließt den
	// vorigen Eintrag, ein gepufferter CSV-Writer darauf bliebe leer.
	var csvBuf bytes.Buffer
	w := csv.NewWriter(&csvBuf)
	_ = w.Write([]string{"id", "stelle", "firma", "empfaenger", "status", "versuche", "gesendet", "fehler"})

	for _, id := range ids {
		row, err := a.Store.Application(ctx, id)
		if err != nil {
			continue
		}
		job, _ := a.Store.Job(ctx, row.JobID)
		_ = w.Write(csvSafe(
			strconv.FormatInt(row.ID, 10), job.Title, job.Company, row.ToEmail,
			row.Status, strconv.Itoa(row.Attempt), sentLocal(row.SentAt), row.Error,
		))
		arts, _ := a.Store.Artifacts(ctx, id)
		for _, art := range arts {
			if err := addFile(zw, fmt.Sprintf("%d/%s", id, filepath.Base(art.Path)), art.Path); err != nil {
				continue
			}
		}
	}
	w.Flush()
	if err := w.Error(); err != nil {
		return "", err
	}
	csvFile, err := zw.Create("applications.csv")
	if err != nil {
		return "", err
	}
	if _, err := csvFile.Write(csvBuf.Bytes()); err != nil {
		return "", err
	}
	if err := zw.Close(); err != nil {
		return "", err
	}
	return path, nil
}

// exportNow ist für Tests austauschbar.
var exportNow = time.Now

// createExportFile legt {utc}.zip exklusiv an. Gibt es die Datei schon
// (zweiter Export in derselben Sekunde), kommt -2, -3, … dazu, statt den
// ersten Export zu überschreiben.
func createExportFile(dir string, now time.Time) (*os.File, string, error) {
	base := now.Format("20060102T150405")
	for i := 1; i <= 1000; i++ {
		name := base + ".zip"
		if i > 1 {
			name = fmt.Sprintf("%s-%d.zip", base, i)
		}
		path := filepath.Join(dir, name)
		f, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o600)
		if err == nil {
			return f, path, nil
		}
		if !os.IsExist(err) {
			return nil, "", err
		}
	}
	return nil, "", fmt.Errorf("zu viele Exporte in %s", base)
}

// exportZone ist die Zeitzone der Spalte „gesendet“. Der Zeitstempel trägt
// den Versatz, damit er eindeutig bleibt.
const exportZone = "Europe/Berlin"

// sentLocal wandelt sent_at (UTC, RFC 3339) in Ortszeit mit Versatz.
func sentLocal(sentAt string) string {
	if sentAt == "" {
		return ""
	}
	t, err := time.Parse(time.RFC3339, sentAt)
	if err != nil {
		return sentAt
	}
	if loc, err := time.LoadLocation(exportZone); err == nil {
		t = t.In(loc)
	}
	return t.Format(time.RFC3339)
}

// csvSafe entschärft Zellen, die eine Tabellenkalkulation als Formel liest
// (Stellentitel und Firmen kommen vom Portal, also von Dritten).
func csvSafe(cells ...string) []string {
	for i, c := range cells {
		if c != "" && strings.ContainsRune("=+-@\t\r", rune(c[0])) {
			cells[i] = "'" + c
		}
	}
	return cells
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
