package worker

import (
	"io/fs"
	"strings"
	"testing"
)

func TestWorkerDoesNotUsePagePDF(t *testing.T) {
	entries, err := fs.ReadDir(FS, ".")
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".py") {
			continue
		}
		b, err := FS.ReadFile(e.Name())
		if err != nil {
			t.Fatal(err)
		}
		if strings.Contains(string(b), "page.pdf") {
			t.Fatalf("%s nutzt page.pdf", e.Name())
		}
	}
}
