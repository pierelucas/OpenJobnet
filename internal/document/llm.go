package document

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"
)

// LetterContent ist die einzige Form, in der das Modell Text liefern darf.
type LetterContent struct {
	Salutation string   `json:"salutation"`
	Paragraphs []string `json:"paragraphs"`
	Closing    string   `json:"closing"`
}

type LLM struct {
	BaseURL string
	Model   string
	APIKey  string
	Client  *http.Client
}

type llmRequest struct {
	Model       string       `json:"model"`
	Messages    []llmMessage `json:"messages"`
	Temperature float64      `json:"temperature"`
}

type llmMessage struct {
	Role    string `json:"role"`
	Content string `json:"content"`
}

type llmResponse struct {
	Choices []struct {
		Message struct {
			Content string `json:"content"`
		} `json:"message"`
	} `json:"choices"`
	Error struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (l *LLM) GenerateLetter(ctx context.Context, prompt string) (LetterContent, error) {
	var out LetterContent
	if l == nil || l.BaseURL == "" || l.Model == "" {
		return out, fmt.Errorf("llm not configured")
	}
	if l.Client == nil {
		l.Client = &http.Client{Timeout: 60 * time.Second}
	}
	body, err := json.Marshal(llmRequest{
		Model: l.Model,
		Messages: []llmMessage{
			{Role: "system", Content: prompt},
			{Role: "user", Content: "Erzeuge das Anschreiben als JSON."},
		},
		Temperature: 0.4,
	})
	if err != nil {
		return out, err
	}
	url := strings.TrimRight(l.BaseURL, "/") + "/chat/completions"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, bytes.NewReader(body))
	if err != nil {
		return out, err
	}
	req.Header.Set("Content-Type", "application/json")
	if l.APIKey != "" {
		req.Header.Set("Authorization", "Bearer "+l.APIKey)
	}
	resp, err := l.Client.Do(req)
	if err != nil {
		return out, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return out, err
	}
	if resp.StatusCode != http.StatusOK {
		return out, fmt.Errorf("llm: %s: %s", resp.Status, strings.TrimSpace(string(raw)))
	}
	var parsed llmResponse
	if err := json.Unmarshal(raw, &parsed); err != nil {
		return out, fmt.Errorf("llm response: %w", err)
	}
	if parsed.Error.Message != "" {
		return out, fmt.Errorf("llm: %s", parsed.Error.Message)
	}
	if len(parsed.Choices) == 0 {
		return out, fmt.Errorf("llm: empty choices")
	}
	if err := json.Unmarshal([]byte(trimCodeFence(parsed.Choices[0].Message.Content)), &out); err != nil {
		return out, fmt.Errorf("llm content: %w", err)
	}
	return out, out.Validate()
}

func trimCodeFence(s string) string {
	s = strings.TrimSpace(s)
	if !strings.HasPrefix(s, "```") {
		return s
	}
	s = strings.TrimPrefix(s, "```json")
	s = strings.TrimPrefix(s, "```")
	s = strings.TrimSuffix(s, "```")
	return strings.TrimSpace(s)
}

// Validate hält HTML und leere Absätze aus dem Brief.
func (c LetterContent) Validate() error {
	if len(c.Paragraphs) == 0 {
		return fmt.Errorf("keine Absätze")
	}
	joined := c.Salutation + " " + strings.Join(c.Paragraphs, " ") + " " + c.Closing
	for _, bad := range []string{"<", ">", "http://", "https://"} {
		if strings.Contains(joined, bad) {
			return fmt.Errorf("unzulässiges Zeichen %q", bad)
		}
	}
	if len([]rune(joined)) > 2500 {
		return fmt.Errorf("zu lang")
	}
	for _, p := range c.Paragraphs {
		if strings.TrimSpace(p) == "" {
			return fmt.Errorf("leerer Absatz")
		}
	}
	return nil
}
