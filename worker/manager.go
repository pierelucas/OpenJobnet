package worker

import (
	"context"
	"sync"
)

// Manager startet den Worker beim ersten Druck und serialisiert alle
// Druckaufträge. Der Daemon startet nie zwei Worker.
type Manager struct {
	Python string
	Script string
	Token  string

	mu   sync.Mutex
	proc *Process
}

func (m *Manager) Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error {
	m.mu.Lock()
	defer m.mu.Unlock()

	if m.proc == nil || !m.proc.Alive() {
		p, err := Start(ctx, m.Python, m.Script, m.Token)
		if err != nil {
			return err
		}
		m.proc = p
	}
	return m.proc.Render(ctx, htmlPath, pdfPath, fontsDir)
}

func (m *Manager) PID() int {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.proc == nil || m.proc.cmd == nil || m.proc.cmd.Process == nil {
		return 0
	}
	return m.proc.cmd.Process.Pid
}

func (m *Manager) Alive() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.proc != nil && m.proc.Alive()
}

func (m *Manager) Stop() {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.proc != nil {
		m.proc.Stop()
		m.proc = nil
	}
}
