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
}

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
