package document

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"html/template"
	"os"
	"path/filepath"
	"strings"
	"time"

	"github.com/pierelucas/SpamThatJob/assets"
	"github.com/pierelucas/SpamThatJob/templates"
)

// Printer ist der PDF-Weg. WeasyPrint im Worker, kein Browser.
type Printer interface {
	Render(ctx context.Context, htmlPath, pdfPath, fontsDir string) error
}

type Renderer struct {
	DataDir  string
	FontsDir string
	Printer  Printer
}

type Artifact struct {
	Path   string
	Bytes  int64
	SHA256 string
}

type LetterData struct {
	SenderName        string
	SenderStreet      string
	SenderZip         string
	SenderCity        string
	SenderPhone       string
	SenderEmail       string
	SenderPlace       string
	RecipientCompany  string
	RecipientLocation string
	Date              string
	Subject           string
	Salutation        string
	Paragraphs        []string
	Closing           string
	Name              string

	FontRegular    string
	FontBold       string
	FontItalic     string
	FontBoldItalic string
}

type CVEntry struct {
	Title  string
	Org    string
	From   string
	To     string
	Points []string
}

type CVData struct {
	Name       string
	Contact    string
	Profile    string
	Experience []CVEntry
	Education  []CVEntry
	Skills     string

	FontRegular string
	FontBold    string
}

// PrepareFonts kopiert die mitgelieferten Schnitte in das Datenverzeichnis.
// Der Druck liest ausschließlich von dort.
func PrepareFonts(dataDir string) error {
	fontsDir := filepath.Join(dataDir, "fonts")
	if err := os.MkdirAll(fontsDir, 0o700); err != nil {
		return err
	}
	entries, err := assets.FS.ReadDir("fonts")
	if err != nil {
		return err
	}
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".ttf") {
			continue
		}
		b, err := assets.FS.ReadFile("fonts/" + e.Name())
		if err != nil {
			return err
		}
		if err := os.WriteFile(filepath.Join(fontsDir, e.Name()), b, 0o600); err != nil {
			return err
		}
	}
	return nil
}

func (r *Renderer) font(name string) string {
	return "file://" + filepath.Join(r.FontsDir, name)
}

func (r *Renderer) letterData(d LetterData) LetterData {
	d.FontRegular = r.font("LiberationSans-Regular.ttf")
	d.FontBold = r.font("LiberationSans-Bold.ttf")
	d.FontItalic = r.font("LiberationSans-Italic.ttf")
	d.FontBoldItalic = r.font("LiberationSans-BoldItalic.ttf")
	return d
}

func (r *Renderer) RenderLetter(ctx context.Context, templateID string, data LetterData, outPDF string) (Artifact, error) {
	if templateID != "din5008-a" && templateID != "din5008-b" && templateID != "plain" {
		return Artifact{}, fmt.Errorf("unknown template %q", templateID)
	}
	b, err := templates.FS.ReadFile("letter/" + templateID + ".html")
	if err != nil {
		return Artifact{}, err
	}
	tpl, err := template.New(templateID).Option("missingkey=zero").Parse(string(b))
	if err != nil {
		return Artifact{}, err
	}
	return r.render(ctx, tpl, r.letterData(data), outPDF)
}

func (r *Renderer) RenderCV(ctx context.Context, data CVData, outPDF string) (Artifact, error) {
	b, err := templates.FS.ReadFile("cv/default.html")
	if err != nil {
		return Artifact{}, err
	}
	tpl, err := template.New("cv").Option("missingkey=zero").Parse(string(b))
	if err != nil {
		return Artifact{}, err
	}
	data.FontRegular = r.font("LiberationSans-Regular.ttf")
	data.FontBold = r.font("LiberationSans-Bold.ttf")
	return r.render(ctx, tpl, data, outPDF)
}

func (r *Renderer) render(ctx context.Context, tpl *template.Template, data any, outPDF string) (Artifact, error) {
	if r.Printer == nil {
		return Artifact{}, fmt.Errorf("printer not configured")
	}
	tmpDir := filepath.Join(r.DataDir, "tmp")
	if err := os.MkdirAll(tmpDir, 0o700); err != nil {
		return Artifact{}, err
	}
	var suffix [8]byte
	if _, err := rand.Read(suffix[:]); err != nil {
		return Artifact{}, err
	}
	htmlPath := filepath.Join(tmpDir, "render-"+hex.EncodeToString(suffix[:])+".html")
	var buf bytes.Buffer
	if err := tpl.Execute(&buf, data); err != nil {
		return Artifact{}, err
	}
	if err := os.WriteFile(htmlPath, buf.Bytes(), 0o600); err != nil {
		return Artifact{}, err
	}
	defer os.Remove(htmlPath)

	if err := os.MkdirAll(filepath.Dir(outPDF), 0o700); err != nil {
		return Artifact{}, err
	}
	if err := r.Printer.Render(ctx, htmlPath, outPDF, r.FontsDir); err != nil {
		return Artifact{}, err
	}

	info, err := os.Stat(outPDF)
	if err != nil {
		return Artifact{}, err
	}
	pdf, err := os.ReadFile(outPDF)
	if err != nil {
		return Artifact{}, err
	}
	sum := sha256.Sum256(pdf)
	return Artifact{Path: outPDF, Bytes: info.Size(), SHA256: hex.EncodeToString(sum[:])}, nil
}

func GermanDate(t time.Time) string {
	months := [...]string{
		"Januar", "Februar", "März", "April", "Mai", "Juni",
		"Juli", "August", "September", "Oktober", "November", "Dezember",
	}
	return fmt.Sprintf("%d. %s %d", t.Day(), months[t.Month()-1], t.Year())
}

func Closing() string {
	return "Mit freundlichen Grüßen"
}

func DefaultParagraphs(company, title string) []string {
	return []string{
		"mit großem Interesse habe ich Ihre Ausschreibung als " + title + " bei " + company + " gelesen. " +
			"Meine bisherige Berufserfahrung passt zu den dort beschriebenen Aufgaben.",
		"Gerne erläutere ich Ihnen in einem Gespräch, wie ich Ihr Team unterstützen kann.",
	}
}
