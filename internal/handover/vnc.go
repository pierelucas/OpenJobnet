package handover

import (
	"fmt"
	"net"
	"os/exec"
	"strconv"
	"sync"
	"time"
)

type VNC struct {
	Port int
	cmd  *exec.Cmd
}

func freePort() (int, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	defer ln.Close()
	return ln.Addr().(*net.TCPAddr).Port, nil
}

// Start öffnet x11vnc auf dem bestehenden Display des Workers. Der Port
// bleibt lokal und wird nie veröffentlicht.
func Start(display string) (*VNC, error) {
	if display == "" {
		return nil, fmt.Errorf("kein Display")
	}
	if _, err := exec.LookPath("x11vnc"); err != nil {
		return nil, fmt.Errorf("x11vnc fehlt: %w", err)
	}
	port, err := freePort()
	if err != nil {
		return nil, err
	}
	cmd := exec.Command("x11vnc",
		"-display", display,
		"-localhost",
		"-rfbport", strconv.Itoa(port),
		"-nopw",
		"-shared",
		"-quiet",
		"-forever",
	)
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	// Kurz prüfen, ob der Port erreichbar wird.
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", port), 200*time.Millisecond)
		if err == nil {
			conn.Close()
			return &VNC{Port: port, cmd: cmd}, nil
		}
		time.Sleep(100 * time.Millisecond)
	}
	_ = cmd.Process.Kill()
	return nil, fmt.Errorf("x11vnc nicht erreichbar")
}

func (v *VNC) Target() string {
	return fmt.Sprintf("127.0.0.1:%d", v.Port)
}

func (v *VNC) Stop() {
	if v == nil || v.cmd == nil || v.cmd.Process == nil {
		return
	}
	_ = v.cmd.Process.Kill()
	_, _ = v.cmd.Process.Wait()
}

type Manager struct {
	mu     sync.Mutex
	jobID  int64
	reason string
	vnc    *VNC
}

func (m *Manager) Start(jobID int64, reason, display string) error {
	m.Stop()
	v, err := Start(display)
	if err != nil {
		return err
	}
	m.mu.Lock()
	m.jobID, m.reason, m.vnc = jobID, reason, v
	m.mu.Unlock()
	return nil
}

func (m *Manager) Stop() {
	m.mu.Lock()
	v := m.vnc
	m.vnc = nil
	m.jobID = 0
	m.reason = ""
	m.mu.Unlock()
	v.Stop()
}

func (m *Manager) Active() (int64, string, string, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.vnc == nil {
		return 0, "", "", false
	}
	return m.jobID, m.reason, m.vnc.Target(), true
}
