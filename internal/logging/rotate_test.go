package logging

import (
	"os"
	"path/filepath"
	"testing"
)

func TestRotatorKeepsThreeFiles(t *testing.T) {
	dir := t.TempDir()
	r, err := New(filepath.Join(dir, "gateway.log"), 10)
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()

	for i := 0; i < 5; i++ {
		if _, err := r.Write([]byte("0123456789")); err != nil {
			t.Fatal(err)
		}
	}
	for _, name := range []string{"gateway.log", "gateway.log.1", "gateway.log.2"} {
		if _, err := os.Stat(filepath.Join(dir, name)); err != nil {
			t.Fatalf("%s missing: %v", name, err)
		}
	}
}
