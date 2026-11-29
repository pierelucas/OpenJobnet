package httpapi

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func testAPI() *API {
	return &API{Token: "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", UIToken: "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210", Version: "test"}
}

func TestHealthRequiresAuth(t *testing.T) {
	h := testAPI().Router()

	for _, tc := range []struct {
		name   string
		header http.Header
		cookie *http.Cookie
		want   int
	}{
		{name: "none", want: 401},
		{name: "bearer", header: http.Header{"Authorization": {"Bearer " + testAPI().Token}}, want: 200},
		// Der Bearer im Cookie ist keine Sitzung, weder unter altem noch neuem Namen.
		{name: "bearer as old cookie", cookie: &http.Cookie{Name: "stj_session", Value: testAPI().Token}, want: 401},
		{name: "bearer as ui cookie", cookie: &http.Cookie{Name: uiCookie, Value: testAPI().Token}, want: 401},
		{name: "ui token as bearer", header: http.Header{"Authorization": {"Bearer " + testAPI().UIToken}}, want: 401},
		{name: "wrong", header: http.Header{"Authorization": {"Bearer nope"}}, want: 401},
	} {
		t.Run(tc.name, func(t *testing.T) {
			req := httptest.NewRequest(http.MethodGet, "/api/health", nil)
			for k, v := range tc.header {
				req.Header[k] = v
			}
			if tc.cookie != nil {
				req.AddCookie(tc.cookie)
			}
			w := httptest.NewRecorder()
			h.ServeHTTP(w, req)
			if w.Code != tc.want {
				t.Fatalf("status = %d, want %d", w.Code, tc.want)
			}
			if tc.want == 401 {
				var body map[string]string
				if err := json.Unmarshal(w.Body.Bytes(), &body); err != nil {
					t.Fatal(err)
				}
				if body["error"] != "unauthorized" {
					t.Fatalf("body = %v", body)
				}
			}
		})
	}
}

func TestHealthBody(t *testing.T) {
	h := testAPI().Router()
	req := httptest.NewRequest(http.MethodGet, "/api/health", nil)
	req.Header.Set("Authorization", "Bearer "+testAPI().Token)
	w := httptest.NewRecorder()
	h.ServeHTTP(w, req)

	var body map[string]any
	if err := json.Unmarshal(w.Body.Bytes(), &body); err != nil {
		t.Fatal(err)
	}
	if body["ok"] != true || body["version"] != "test" || body["worker"] != false {
		t.Fatalf("body = %v", body)
	}
}
