package httpapi

import (
	"bytes"
	"context"
	"encoding/json"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

type fakePrinter struct{}

func (fakePrinter) Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error {
	b, err := os.ReadFile(htmlPath)
	if err != nil {
		return err
	}
	if strings.Contains(string(b), "http:") {
		return os.ErrInvalid
	}
	return os.WriteFile(pdfPath, []byte("%PDF-1.7\nfake\n"), 0o600)
}

// testUIToken ist der UI-Login der Tests, getrennt vom Bearer "t0ken".
const testUIToken = "ui-0123456789abcdef0123456789abcdef"

func noRedirect() *http.Client {
	return &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error {
		return http.ErrUseLastResponse
	}}
}

func newTestAPI(t *testing.T) (*API, *httptest.Server) {
	t.Helper()
	dir := t.TempDir()
	st, err := store.Open(context.Background(), filepath.Join(dir, "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { st.Close() })
	secretsPath := filepath.Join(dir, "secrets.json")
	if err := secret.Ensure(secretsPath); err != nil {
		t.Fatal(err)
	}
	if err := document.PrepareFonts(dir); err != nil {
		t.Fatal(err)
	}
	a := &app.App{
		Store:       st,
		DataDir:     dir,
		SecretsPath: secretsPath,
		TokenPath:   filepath.Join(dir, "mcp.token"),
		Renderer: &document.Renderer{
			DataDir:  dir,
			FontsDir: filepath.Join(dir, "fonts"),
			Printer:  fakePrinter{},
		},
	}
	a.UITokenPath = filepath.Join(dir, "ui.token")
	api := &API{App: a, Token: "t0ken", UIToken: testUIToken, Version: "test"}
	srv := httptest.NewServer(api.Router())
	t.Cleanup(srv.Close)
	return api, srv
}

func TestLoginAndUI(t *testing.T) {
	_, srv := newTestAPI(t)

	resp, err := noRedirect().Get(srv.URL + "/")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusSeeOther {
		t.Fatalf("unauthenticated / = %d", resp.StatusCode)
	}
	if loc := resp.Header.Get("Location"); !strings.HasPrefix(loc, "/login") {
		t.Fatalf("redirect = %q", loc)
	}

	form := url.Values{"token": {testUIToken}}
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/login", strings.NewReader(form.Encode()))
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	resp, err = (&http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}).Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusSeeOther {
		t.Fatalf("login = %d", resp.StatusCode)
	}
	var session *http.Cookie
	for _, c := range resp.Cookies() {
		if c.Name == uiCookie {
			session = c
		}
	}
	if session == nil {
		t.Fatal("no session cookie")
	}

	req, _ = http.NewRequest(http.MethodGet, srv.URL+"/", nil)
	req.AddCookie(session)
	resp, err = http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body := new(bytes.Buffer)
	_, _ = body.ReadFrom(resp.Body)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("dashboard = %d", resp.StatusCode)
	}
	for _, want := range []string{"primer.css", `data-color-mode="light"`, "Kein aktiver Lauf"} {
		if !strings.Contains(body.String(), want) {
			t.Fatalf("dashboard missing %q", want)
		}
	}
}

func TestUploadAndPreview(t *testing.T) {
	_, srv := newTestAPI(t)

	pdf := []byte("%PDF-1.7\nfake\n")
	var buf bytes.Buffer
	mw := multipart.NewWriter(&buf)
	_ = mw.WriteField("name", "Test CV")
	fw, _ := mw.CreateFormFile("file", "cv.pdf")
	_, _ = fw.Write(pdf)
	_ = mw.Close()

	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/cv", &buf)
	req.Header.Set("Content-Type", mw.FormDataContentType())
	req.Header.Set("Authorization", "Bearer t0ken")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusCreated {
		b := new(bytes.Buffer)
		_, _ = b.ReadFrom(resp.Body)
		t.Fatalf("upload = %d %s", resp.StatusCode, b.String())
	}

	preview, err := noRedirect().Get(srv.URL + "/documents/letters/preview.pdf")
	if err != nil {
		t.Fatal(err)
	}
	defer preview.Body.Close()
	if preview.StatusCode != http.StatusSeeOther {
		t.Fatalf("preview without session = %d", preview.StatusCode)
	}
}

func TestMCPCannotResend(t *testing.T) {
	_, srv := newTestAPI(t)
	req, _ := http.NewRequest(http.MethodPost, srv.URL+"/api/applications/1/resend", nil)
	req.Header.Set("Authorization", "Bearer t0ken")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("mcp resend = %d", resp.StatusCode)
	}
}

func TestAPISettingsRejectsIncompleteSender(t *testing.T) {
	_, srv := newTestAPI(t)
	body, _ := json.Marshal(map[string]string{"name": ""})
	req, _ := http.NewRequest(http.MethodPut, srv.URL+"/api/settings/sender", bytes.NewReader(body))
	req.Header.Set("Authorization", "Bearer t0ken")
	req.Header.Set("Content-Type", "application/json")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("sender = %d", resp.StatusCode)
	}
}

func bearerJSON(t *testing.T, method, u, body string) *http.Response {
	t.Helper()
	req, _ := http.NewRequest(method, u, strings.NewReader(body))
	req.Header.Set("Authorization", "Bearer t0ken")
	req.Header.Set("Content-Type", "application/json")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { resp.Body.Close() })
	return resp
}

func TestHandoverContinueWithoutHandover(t *testing.T) {
	_, srv := newTestAPI(t)
	if resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/handover/5/continue", ""); resp.StatusCode != http.StatusNotFound {
		t.Fatalf("continue = %d", resp.StatusCode)
	}
}

func TestJobsEnrichAPIValidatesIDs(t *testing.T) {
	_, srv := newTestAPI(t)
	if resp := bearerJSON(t, http.MethodPost, srv.URL+"/api/jobs/enrich", `{"ids":[]}`); resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("enrich = %d", resp.StatusCode)
	}
}
