package app

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"strings"

	"github.com/pierelucas/SpamThatJob/internal/document"
)

type CVJSON struct {
	Name    string `json:"name"`
	Contact struct {
		Email string `json:"email"`
		Phone string `json:"phone"`
		City  string `json:"city"`
	} `json:"contact"`
	Profile    string            `json:"profile"`
	Experience []CVJSONEntry     `json:"experience"`
	Education  []CVJSONEntry     `json:"education"`
	Skills     []string          `json:"skills"`
	Extra      map[string]string `json:"-"`
}

type CVJSONEntry struct {
	Title  string   `json:"title"`
	Org    string   `json:"org"`
	From   string   `json:"from"`
	To     string   `json:"to"`
	Points []string `json:"points"`
}

func ParseCV(raw string) (document.CVData, error) {
	var in CVJSON
	if err := json.Unmarshal([]byte(raw), &in); err != nil {
		return document.CVData{}, fmt.Errorf("lebenslauf json: %w", err)
	}
	if strings.TrimSpace(in.Name) == "" {
		return document.CVData{}, fmt.Errorf("name fehlt")
	}
	contact := []string{}
	for _, v := range []string{in.Contact.Email, in.Contact.Phone, in.Contact.City} {
		if strings.TrimSpace(v) != "" {
			contact = append(contact, v)
		}
	}
	out := document.CVData{
		Name:    in.Name,
		Contact: strings.Join(contact, " · "),
		Profile: in.Profile,
		Skills:  strings.Join(in.Skills, ", "),
	}
	for _, e := range in.Experience {
		out.Experience = append(out.Experience, document.CVEntry{
			Title: e.Title, Org: e.Org, From: e.From, To: e.To, Points: e.Points,
		})
	}
	for _, e := range in.Education {
		out.Education = append(out.Education, document.CVEntry{
			Title: e.Title, Org: e.Org, From: e.From, To: e.To, Points: e.Points,
		})
	}
	return out, nil
}

func sha256Hex(b []byte) string {
	sum := sha256.Sum256(b)
	return hex.EncodeToString(sum[:])
}
