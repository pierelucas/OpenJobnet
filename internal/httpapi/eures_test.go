package httpapi

import (
	"context"
	"net/http"
	"net/url"
	"strings"
	"testing"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/source/eures"
)

type stubEURES struct{}

func (stubEURES) Contacts(context.Context, string) ([]source.Contact, error) { return nil, nil }
func (stubEURES) Status(context.Context) eures.Status {
	return eures.Status{RequestsToday: 3, DailyLimit: 50}
}

// EURES-Schalter: lesen mit Bearer, schalten nur aus der UI-Sitzung.
func TestEURESToggle(t *testing.T) {
	api, srv := newTestAPI(t)
	api.App.EURES = stubEURES{}
	resp := bearerDo(t, http.MethodGet, srv.URL+"/api/eures", "")
	raw := readBody(t, resp)
	resp.Body.Close()
	if resp.StatusCode != 200 || !strings.Contains(raw, `"enabled":true`) || !strings.Contains(raw, `"requests_today":3`) {
		t.Fatalf("get = %d %s", resp.StatusCode, raw)
	}
	resp = bearerDo(t, http.MethodPut, srv.URL+"/api/eures", `{"enabled":false}`)
	resp.Body.Close()
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("bearer put = %d", resp.StatusCode)
	}
	c := cookieClient(t, srv.URL)
	r, err := c.PostForm(srv.URL+"/portals/eures", url.Values{"enabled": {"0"}})
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	if api.App.EURESEnabled(context.Background()) {
		t.Fatal("still enabled")
	}
	page, _ := c.Get(srv.URL + "/portals")
	body := readBody(t, page)
	page.Body.Close()
	if !strings.Contains(body, `id="eures"`) || !strings.Contains(body, "Sicherheitsabfrage der Arbeitsagentur") || !strings.Contains(body, "Einschalten") {
		t.Fatal("portals page lacks EURES box")
	}
	resp = sessionDo(t, c, http.MethodPut, srv.URL+"/api/eures", `{"enabled":true}`)
	raw = readBody(t, resp)
	resp.Body.Close()
	if resp.StatusCode != 200 || !strings.Contains(raw, `"enabled":true`) {
		t.Fatalf("session put = %d %s", resp.StatusCode, raw)
	}
}
