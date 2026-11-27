package secret

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestEnsureCreatesPrivateFile(t *testing.T) {
	path := filepath.Join(t.TempDir(), "secrets.json")
	if err := Ensure(path); err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Fatalf("mode = %04o", info.Mode().Perm())
	}
	if _, err := Load(path); err != nil {
		t.Fatal(err)
	}
}

func TestLoadRejectsLooseMode(t *testing.T) {
	path := filepath.Join(t.TempDir(), "secrets.json")
	if err := os.WriteFile(path, []byte(`{}`), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.Chmod(path, 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := Load(path); err == nil {
		t.Fatal("expected mode error")
	}
}

func TestTokenIsStableAndHex(t *testing.T) {
	path := filepath.Join(t.TempDir(), "mcp.token")
	a, err := EnsureToken(path)
	if err != nil {
		t.Fatal(err)
	}
	if len(a) != 64 || strings.Trim(a, "0123456789abcdef") != "" {
		t.Fatalf("token = %q", a)
	}
	b, err := EnsureToken(path)
	if err != nil {
		t.Fatal(err)
	}
	if a != b {
		t.Fatal("token changed")
	}
	c, err := RotateToken(path)
	if err != nil {
		t.Fatal(err)
	}
	if c == a {
		t.Fatal("rotate did not change token")
	}
}

func TestEqual(t *testing.T) {
	if !Equal("abc", "abc") {
		t.Fatal("equal")
	}
	if Equal("abc", "abd") || Equal("abc", "ab") {
		t.Fatal("must differ")
	}
}
