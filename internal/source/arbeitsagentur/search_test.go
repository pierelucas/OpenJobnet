package arbeitsagentur

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/source"
)

func TestSearchParsesListings(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-API-Key") == "" {
			t.Error("missing api key")
		}
		if r.URL.Query().Get("page") != "2" {
			t.Errorf("page = %q", r.URL.Query().Get("page"))
		}
		_, _ = w.Write([]byte(`{"maxErgebnisse":60,"stellenangebote":[
			{"titel":"Admin","beruf":"IT","refnr":"r1","arbeitgeber":"Firma","arbeitsort":{"ort":"Minden","plz":"32423"}}
		]}`))
	}))
	defer srv.Close()

	a := &Adapter{BaseURL: srv.URL, APIKey: "k", Client: &http.Client{Timeout: time.Second}}
	list, done, err := a.Search(context.Background(), source.Query{Was: "it", Wo: "minden", UmkreisKM: 25, Size: 25}, 2)
	if err != nil {
		t.Fatal(err)
	}
	if done {
		t.Fatal("page 2 of 60 is not done")
	}
	if len(list) != 1 || list[0].ExternalID != "r1" || list[0].Company != "Firma" {
		t.Fatalf("list = %+v", list)
	}
	if list[0].URL == "" {
		t.Fatal("missing url")
	}
}
