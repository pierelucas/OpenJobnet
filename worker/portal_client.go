package worker

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
)

type PortalStatus struct {
	State   string `json:"state"`
	Reason  string `json:"reason"`
	Display string `json:"display"`
	Error   string `json:"error,omitempty"`
}

type PortalOpenRequest struct {
	ProfileDir string       `json:"profile_dir"`
	URL        string       `json:"url"`
	Locale     string       `json:"locale"`
	Timezone   string       `json:"timezone"`
	Humanize   bool         `json:"humanize"`
	Proxy      *ProxyConfig `json:"proxy,omitempty"`
	// ConsentSelector ist der Knopf, der den Cookie-Hinweis ablehnt.
	ConsentSelector string `json:"consent_selector,omitempty"`
	// Login-Marker des Providers (source.LoginSpec). Leer: nur die
	// allgemeine Erkennung (Passwortfeld, Captcha).
	LoginSelectors   []string `json:"login_selectors,omitempty"`
	LoggedInSelector string   `json:"logged_in_selector,omitempty"`
	LoginURLPrefixes []string `json:"login_url_prefixes,omitempty"`
}

// PageCandidate ist eine Adresse, die der Worker im Kontaktblock fand.
type PageCandidate struct {
	Email   string `json:"email"`
	Context string `json:"context"`
	Mailto  bool   `json:"mailto"`
}

// ProxyConfig geht nur an den Worker. String() verdeckt das Passwort, damit
// ein versehentliches Loggen es nicht ausgibt.
type ProxyConfig struct {
	Server   string `json:"server"`
	Username string `json:"username"`
	Password string `json:"password"`
}

func (p *Process) PortalOpen(ctx context.Context, req PortalOpenRequest) (PortalStatus, error) {
	var out PortalStatus
	return out, p.call(ctx, http.MethodPost, "/portal/open", req, &out)
}

func (p *Process) PortalStatus(ctx context.Context) (PortalStatus, error) {
	var out PortalStatus
	return out, p.call(ctx, http.MethodGet, "/portal/status", nil, &out)
}

func (p *Process) PortalContinue(ctx context.Context) (PortalStatus, error) {
	var out PortalStatus
	return out, p.call(ctx, http.MethodPost, "/portal/continue", map[string]any{}, &out)
}

func (p *Process) PortalContacts(ctx context.Context, selector, heading string) ([]PageCandidate, error) {
	var out struct {
		Candidates []PageCandidate `json:"candidates"`
	}
	err := p.call(ctx, http.MethodPost, "/portal/contacts", map[string]string{"selector": selector, "heading": heading}, &out)
	return out.Candidates, err
}

func (p *Process) PortalClose(ctx context.Context) (PortalStatus, error) {
	var out PortalStatus
	return out, p.call(ctx, http.MethodPost, "/portal/close", map[string]any{}, &out)
}

func (p *Process) call(ctx context.Context, method, path string, in, out any) error {
	if !p.Alive() {
		return ErrUnavailable
	}
	var body io.Reader
	if in != nil {
		b, err := json.Marshal(in)
		if err != nil {
			return err
		}
		body = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, p.URL+path, body)
	if err != nil {
		return err
	}
	if in != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	req.Header.Set("Authorization", "Bearer "+p.Token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusCreated {
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		return fmt.Errorf("worker %s: %s: %s", path, resp.Status, string(b))
	}
	return json.NewDecoder(resp.Body).Decode(out)
}

func (c ProxyConfig) String() string {
	pw := ""
	if c.Password != "" {
		pw = "***"
	}
	return fmt.Sprintf("{server:%s username:%s password:%s}", c.Server, c.Username, pw)
}

func (c ProxyConfig) GoString() string { return c.String() }
