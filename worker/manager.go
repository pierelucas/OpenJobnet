package worker

import (
	"context"
	"sync"
)

// Manager startet den Worker beim ersten Bedarf. Der Daemon startet nie zwei
// Worker. Druckaufträge sind serialisiert; eine laufende Portal-Sitzung
// blockiert den Druck nicht (der E-Mail-Kanal wartet nicht, §9.3).
type Manager struct {
	Python string
	Script string
	Token  string

	mu       sync.Mutex // schützt proc
	renderMu sync.Mutex // ein Druck zur Zeit
	portalMu sync.Mutex // ein Portal-Aufruf zur Zeit
	proc     *Process
}

func (m *Manager) process(ctx context.Context) (*Process, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.proc == nil || !m.proc.Alive() {
		p, err := Start(ctx, m.Python, m.Script, m.Token)
		if err != nil {
			return nil, err
		}
		m.proc = p
	}
	return m.proc, nil
}

func (m *Manager) Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error {
	m.renderMu.Lock()
	defer m.renderMu.Unlock()
	p, err := m.process(ctx)
	if err != nil {
		return err
	}
	return p.Render(ctx, htmlPath, pdfPath, fontsDir)
}

func (m *Manager) PortalOpen(ctx context.Context, req PortalOpenRequest) (PortalStatus, error) {
	m.portalMu.Lock()
	defer m.portalMu.Unlock()
	p, err := m.process(ctx)
	if err != nil {
		return PortalStatus{}, err
	}
	return p.PortalOpen(ctx, req)
}

func (m *Manager) PortalStatus(ctx context.Context) (PortalStatus, error) {
	p, err := m.process(ctx)
	if err != nil {
		return PortalStatus{}, err
	}
	return p.PortalStatus(ctx)
}

func (m *Manager) PortalContinue(ctx context.Context) (PortalStatus, error) {
	m.portalMu.Lock()
	defer m.portalMu.Unlock()
	p, err := m.process(ctx)
	if err != nil {
		return PortalStatus{}, err
	}
	return p.PortalContinue(ctx)
}

func (m *Manager) PortalContacts(ctx context.Context, selector, heading string) ([]PageCandidate, error) {
	m.portalMu.Lock()
	defer m.portalMu.Unlock()
	p, err := m.process(ctx)
	if err != nil {
		return nil, err
	}
	return p.PortalContacts(ctx, selector, heading)
}

// PortalClose beendet die Browser-Sitzung. Läuft kein Worker, ist nichts zu tun.
func (m *Manager) PortalClose(ctx context.Context) error {
	m.portalMu.Lock()
	defer m.portalMu.Unlock()
	m.mu.Lock()
	p := m.proc
	m.mu.Unlock()
	if p == nil || !p.Alive() {
		return nil
	}
	_, err := p.PortalClose(ctx)
	return err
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
