package worker

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"strings"
	"sync"
	"time"
)

var ErrUnavailable = errors.New("worker unavailable")

type Process struct {
	URL   string
	Token string

	cmd   *exec.Cmd
	done  chan struct{}
	mu    sync.Mutex
	alive bool
}

// Start startet den Python-Worker und liest genau eine READY-Zeile.
func Start(ctx context.Context, python, script, token string) (*Process, error) {
	if python == "" {
		return nil, ErrUnavailable
	}
	if _, err := os.Stat(python); err != nil {
		return nil, fmt.Errorf("%w: %v", ErrUnavailable, err)
	}
	if _, err := os.Stat(script); err != nil {
		return nil, fmt.Errorf("%w: %v", ErrUnavailable, err)
	}

	cmd := exec.CommandContext(ctx, python, script)
	cmd.Env = append(os.Environ(),
		"STJ_WORKER_TOKEN="+token,
		"STJ_WORKER_ADDR=127.0.0.1:0",
		"PYTHONUNBUFFERED=1",
	)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	if err := cmd.Start(); err != nil {
		return nil, err
	}

	type ready struct {
		url string
		err error
	}
	ch := make(chan ready, 1)
	go func() {
		sc := bufio.NewScanner(stdout)
		for sc.Scan() {
			line := strings.TrimSpace(sc.Text())
			if strings.HasPrefix(line, "READY ") {
				ch <- ready{url: strings.TrimSpace(strings.TrimPrefix(line, "READY "))}
				// Restliches stdout verwerfen, damit der Prozess nicht blockiert.
				io.Copy(io.Discard, stdout)
				return
			}
		}
		ch <- ready{err: fmt.Errorf("%w: %s", ErrUnavailable, strings.TrimSpace(stderr.String()))}
	}()

	select {
	case <-ctx.Done():
		_ = cmd.Process.Kill()
		return nil, ctx.Err()
	case r := <-ch:
		if r.err != nil {
			_ = cmd.Process.Kill()
			return nil, r.err
		}
		p := &Process{URL: r.url, Token: token, cmd: cmd, done: make(chan struct{}), alive: true}
		go func() {
			_ = cmd.Wait()
			p.mu.Lock()
			p.alive = false
			p.mu.Unlock()
			close(p.done)
		}()
		return p, nil
	case <-time.After(20 * time.Second):
		_ = cmd.Process.Kill()
		return nil, fmt.Errorf("%w: no READY", ErrUnavailable)
	}
}

func (p *Process) Alive() bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.alive
}

func (p *Process) Stop() {
	if p == nil || p.cmd == nil || p.cmd.Process == nil {
		return
	}
	_ = p.cmd.Process.Signal(os.Interrupt)
	select {
	case <-p.done:
	case <-time.After(3 * time.Second):
		_ = p.cmd.Process.Kill()
	}
}

type renderRequest struct {
	HTMLPath string `json:"html_path"`
	PDFPath  string `json:"pdf_path"`
	FontsDir string `json:"fonts_dir"`
}

func (p *Process) Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error {
	if !p.Alive() {
		return ErrUnavailable
	}
	body, err := json.Marshal(renderRequest{HTMLPath: htmlPath, PDFPath: pdfPath, FontsDir: fontsDir})
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, p.URL+"/render", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+p.Token)

	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		return fmt.Errorf("worker render: %s: %s", resp.Status, strings.TrimSpace(string(b)))
	}
	return nil
}
