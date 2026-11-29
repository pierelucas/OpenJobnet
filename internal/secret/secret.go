package secret

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
)

// Secrets ist der einzige Ort für Zugangsdaten. Die Datei ist 0600.
type Secrets struct {
	SMTP    map[string]AccountSecret `json:"smtp"`
	Proxies map[string]ProxySecret   `json:"proxies"`
	LLM     LLMSecret                `json:"llm"`
}

type AccountSecret struct {
	Password     string `json:"password"`
	IMAPPassword string `json:"imap_password"`
}

type ProxySecret struct {
	Password string `json:"password"`
}

type LLMSecret struct {
	APIKey string `json:"api_key"`
}

func empty() Secrets {
	return Secrets{
		SMTP:    map[string]AccountSecret{},
		Proxies: map[string]ProxySecret{},
	}
}

// Ensure legt die Datei an, wenn sie fehlt, und prüft in jedem Fall 0600.
func Ensure(path string) error {
	if _, err := os.Stat(path); os.IsNotExist(err) {
		if err := write(path, empty()); err != nil {
			return err
		}
	} else if err != nil {
		return err
	}
	return checkMode(path)
}

func Load(path string) (Secrets, error) {
	var out Secrets
	if err := checkMode(path); err != nil {
		return out, err
	}
	b, err := os.ReadFile(path)
	if err != nil {
		return out, err
	}
	if err := json.Unmarshal(b, &out); err != nil {
		return out, fmt.Errorf("secrets: %w", err)
	}
	if out.SMTP == nil {
		out.SMTP = map[string]AccountSecret{}
	}
	if out.Proxies == nil {
		out.Proxies = map[string]ProxySecret{}
	}
	return out, nil
}

func Save(path string, s Secrets) error {
	return write(path, s)
}

func write(path string, s Secrets) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	b, err := json.MarshalIndent(s, "", "  ")
	if err != nil {
		return err
	}
	b = append(b, '\n')
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, b, 0o600); err != nil {
		return err
	}
	if err := os.Chmod(tmp, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func checkMode(path string) error {
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	if info.Mode().Perm() != 0o600 {
		return fmt.Errorf("%s has mode %04o, want 0600", path, info.Mode().Perm())
	}
	return nil
}

// EnsureToken liest den Bearer oder erzeugt ihn einmalig.
func EnsureToken(path string) (string, error) {
	if b, err := os.ReadFile(path); err == nil {
		if len(b) < 32 {
			return "", fmt.Errorf("%s is too short", path)
		}
		return string(b), nil
	} else if !os.IsNotExist(err) {
		return "", err
	}

	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	token := hex.EncodeToString(buf)
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return "", err
	}
	if err := os.WriteFile(path, []byte(token), 0o600); err != nil {
		return "", err
	}
	if err := os.Chmod(path, 0o600); err != nil {
		return "", err
	}
	return token, nil
}

// EnsureUIToken liest oder erzeugt den UI-Token. Er darf nie dem Bearer
// gleichen; created meldet eine Neuanlage (Migration alter Installationen).
func EnsureUIToken(path, bearer string) (token string, created bool, err error) {
	_, statErr := os.Stat(path)
	created = os.IsNotExist(statErr)
	token, err = EnsureToken(path)
	if err != nil {
		return "", false, err
	}
	if Equal(token, bearer) {
		token, err = RotateToken(path)
		if err != nil {
			return "", false, err
		}
		created = true
	}
	if err := checkMode(path); err != nil {
		return "", false, err
	}
	return token, created, nil
}

// RotateToken ersetzt den Bearer und gibt den neuen Wert zurück.
func RotateToken(path string) (string, error) {
	if err := os.Remove(path); err != nil && !os.IsNotExist(err) {
		return "", err
	}
	return EnsureToken(path)
}

func Equal(a, b string) bool {
	if len(a) != len(b) {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}
