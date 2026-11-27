package daemon

import (
	"context"
	"net"
	"strconv"
	"testing"
	"time"
)

func TestBusyPortFailsFast(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	port := ln.Addr().(*net.TCPAddr).Port

	cfg := Config{Bind: "127.0.0.1", Port: port, DataDir: t.TempDir()}
	d, err := New(cfg, "test")
	if err != nil {
		t.Fatal(err)
	}

	done := make(chan error, 1)
	go func() { done <- d.Run(context.Background()) }()

	select {
	case err := <-done:
		if err == nil {
			t.Fatal("expected listen error")
		}
	case <-time.After(10 * time.Second):
		t.Fatalf("Run hung on busy port %d", port)
	}
}

func TestConfigDefaults(t *testing.T) {
	cfg, err := LoadConfig("")
	if err != nil {
		t.Fatal(err)
	}
	if cfg.Bind != "127.0.0.1" || cfg.Port != 47321 {
		t.Fatalf("cfg = %+v", cfg)
	}
	if cfg.Addr() != "127.0.0.1:47321" {
		t.Fatalf("addr = %s", cfg.Addr())
	}
	if strconv.Itoa(cfg.Port) == "" {
		t.Fatal("unreachable")
	}
}
