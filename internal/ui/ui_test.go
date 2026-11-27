package ui

import (
	"io/fs"
	"strings"
	"testing"
)

func TestNoExternalUIAssets(t *testing.T) {
	err := fs.WalkDir(FS, "templates", func(path string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return err
		}
		b, err := fs.ReadFile(FS, path)
		if err != nil {
			return err
		}
		text := string(b)
		for _, bad := range []string{"unpkg.com", "jsdelivr", "@primer/react"} {
			if strings.Contains(text, bad) {
				t.Errorf("%s enthält %q", path, bad)
			}
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
}

func TestLayoutUsesPrimer(t *testing.T) {
	b, err := FS.ReadFile("templates/layout.html")
	if err != nil {
		t.Fatal(err)
	}
	text := string(b)
	for _, want := range []string{"primer.css", `data-color-mode`, "data-light-theme", "data-dark-theme", "stj_color_mode"} {
		if !strings.Contains(text, want) {
			t.Fatalf("layout missing %q", want)
		}
	}
}
