// Package worker bettet die Python-Dateien ein und schreibt sie beim Start
// in das Datenverzeichnis. Der Daemon startet keinen Browser.
package worker

import (
	"embed"
	"os"
	"path/filepath"
)

//go:embed spamthatjob_worker.py print.py portal.py requirements.txt
var FS embed.FS

func Extract(dir string) error {
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	for _, name := range []string{"spamthatjob_worker.py", "print.py", "portal.py"} {
		b, err := FS.ReadFile(name)
		if err != nil {
			return err
		}
		p := filepath.Join(dir, name)
		if err := os.WriteFile(p, b, 0o600); err != nil {
			return err
		}
	}
	return nil
}
