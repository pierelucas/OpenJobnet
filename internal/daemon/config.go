package daemon

import (
	"fmt"
	"os"
	"path/filepath"
	"strconv"

	"github.com/BurntSushi/toml"
)

type Config struct {
	Bind         string `toml:"bind"`
	Port         int    `toml:"port"`
	DataDir      string `toml:"data_dir"`
	WorkerPython string `toml:"worker_python"`
}

func (c Config) Addr() string {
	return c.Bind + ":" + strconv.Itoa(c.Port)
}

func DefaultConfigPath() string {
	if base := os.Getenv("XDG_CONFIG_HOME"); base != "" {
		return filepath.Join(base, "spamthatjob", "config.toml")
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return ""
	}
	return filepath.Join(home, ".config", "spamthatjob", "config.toml")
}

func DefaultDataDir() string {
	if base := os.Getenv("XDG_DATA_HOME"); base != "" {
		return filepath.Join(base, "spamthatjob")
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return ""
	}
	return filepath.Join(home, ".local", "share", "spamthatjob")
}

// LoadConfig liest die Datei, wenn sie existiert. Fehlt sie, gelten die
// Voreinstellungen aus ARCHITECTURE §16. Environment überschreibt nichts.
func LoadConfig(path string) (Config, error) {
	cfg := Config{
		Bind:    "127.0.0.1",
		Port:    47321,
		DataDir: DefaultDataDir(),
	}
	if path == "" {
		path = DefaultConfigPath()
	}

	info, err := os.Stat(path)
	switch {
	case err == nil:
		if info.IsDir() {
			return cfg, fmt.Errorf("%s is a directory", path)
		}
		if _, err := toml.DecodeFile(path, &cfg); err != nil {
			return cfg, err
		}
	case os.IsNotExist(err):
		// Voreinstellungen.
	default:
		return cfg, err
	}

	if cfg.Bind == "" {
		cfg.Bind = "127.0.0.1"
	}
	if cfg.Port == 0 {
		cfg.Port = 47321
	}
	if cfg.DataDir == "" {
		cfg.DataDir = DefaultDataDir()
	}
	cfg.DataDir = expandHome(cfg.DataDir)
	cfg.WorkerPython = expandHome(cfg.WorkerPython)
	if cfg.DataDir == "" {
		return cfg, fmt.Errorf("data_dir is empty and no home directory is known")
	}
	return cfg, nil
}

func expandHome(p string) string {
	if p == "" || p[0] != '~' {
		return p
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return p
	}
	if len(p) == 1 {
		return home
	}
	if p[1] == '/' {
		return filepath.Join(home, p[2:])
	}
	return p
}
