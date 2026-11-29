package source

import (
	"net/http"
	"testing"
)

type loginStub struct{ stubProvider }

func (l loginStub) Info() Info { return Info{ID: l.id, Name: l.id, NeedsLogin: true} }
func (l loginStub) Login() LoginSpec {
	return LoginSpec{URL: "https://portal.example/login", LoginURLPrefixes: []string{"https://portal.example/login", "https://sso.example/"}}
}

type lyingStub struct{ stubProvider }

func (l lyingStub) Info() Info { return Info{ID: l.id, Name: l.id, NeedsLogin: true} }

func TestLoginInterfaceIsOptional(t *testing.T) {
	if RequiresLogin(stubProvider{"a"}) {
		t.Fatal("plain provider requires login")
	}
	if _, ok := LoginOf(stubProvider{"a"}); ok {
		t.Fatal("LoginOf on plain provider")
	}
	lp := loginStub{stubProvider{"l"}}
	if !RequiresLogin(lp) {
		t.Fatal("login provider not detected")
	}
	spec, ok := LoginOf(lp)
	if !ok || spec.CheckURL != spec.URL {
		t.Fatalf("CheckURL default: %+v", spec)
	}
	r := NewRegistry()
	if err := r.Register(lp); err != nil {
		t.Fatalf("register login provider: %v", err)
	}
	if err := r.Register(lyingStub{stubProvider{"x"}}); err == nil {
		t.Fatal("NeedsLogin without Login() accepted")
	}
}

func TestLoginExpiredHTTP(t *testing.T) {
	spec := loginStub{stubProvider{"l"}}.Login()
	cases := []struct {
		status int
		url    string
		want   bool
	}{
		{200, "https://portal.example/jobs?page=2", false},
		{401, "https://portal.example/jobs", true},
		{403, "https://portal.example/jobs", true},
		{200, "https://portal.example/login?next=/jobs", true},
		{200, "https://PORTAL.example/Login#x", true},
		{200, "https://sso.example/auth", true},
		{200, "https://portal.example/loginhelp-no", true}, // Präfix, bewusst einfach
		{200, "", false},
		{http.StatusNotFound, "https://portal.example/x", false},
	}
	for _, c := range cases {
		if got := LoginExpiredHTTP(c.status, c.url, spec); got != c.want {
			t.Errorf("%d %q = %t, want %t", c.status, c.url, got, c.want)
		}
	}
}
