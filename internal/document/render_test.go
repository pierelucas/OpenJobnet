package document

import (
	"strings"
	"testing"
	"time"

	"github.com/pierelucas/SpamThatJob/templates"
)

func TestLetterTemplatesArePlain(t *testing.T) {
	for _, name := range []string{"din5008-a", "din5008-b", "plain"} {
		b, err := templates.FS.ReadFile("letter/" + name + ".html")
		if err != nil {
			t.Fatal(err)
		}
		text := string(b)
		for _, bad := range []string{"http:", "https:", "<script", "<iframe", `class="btn`, "flash"} {
			if strings.Contains(text, bad) {
				t.Errorf("%s enthält %q", name, bad)
			}
		}
		if !strings.Contains(text, "@font-face") || !strings.Contains(text, "A4") {
			t.Errorf("%s ohne Schrift oder A4", name)
		}
	}
}

func TestValidateLetterContent(t *testing.T) {
	good := LetterContent{Salutation: "Sehr geehrte Damen und Herren,", Paragraphs: []string{"Text."}, Closing: "Mit freundlichen Grüßen"}
	if err := good.Validate(); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []LetterContent{
		{Salutation: "x", Paragraphs: nil, Closing: "y"},
		{Salutation: "x", Paragraphs: []string{"<b>fett</b>"}, Closing: "y"},
		{Salutation: "x", Paragraphs: []string{" "}, Closing: "y"},
	} {
		if err := bad.Validate(); err == nil {
			t.Fatalf("accepted %+v", bad)
		}
	}
}

func TestGermanDate(t *testing.T) {
	if got := GermanDate(time.Date(2026, 1, 2, 0, 0, 0, 0, time.UTC)); got != "2. Januar 2026" {
		t.Fatalf("got %q", got)
	}
}
