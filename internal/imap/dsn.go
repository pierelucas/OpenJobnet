package imap

import (
	"regexp"
	"strings"
)

var (
	originalID = regexp.MustCompile(`(?im)^Original-Message-ID:\s*<?([^>\s]+)>?`)
	diagnostic = regexp.MustCompile(`(?im)^Diagnostic-Code:\s*(.+)$`)
	action     = regexp.MustCompile(`(?im)^Action:\s*(.+)$`)
)

// ParseDSN liest aus einer Unzustellbarkeitsnachricht die ursprüngliche
// Message-Id und den Diagnosecode. Kein Anhang, kein fremder Inhalt.
func ParseDSN(raw []byte) (messageID, reason string, ok bool) {
	text := string(raw)
	lower := strings.ToLower(text)
	if !strings.Contains(lower, "message/delivery-status") &&
		!strings.Contains(lower, "multipart/report") {
		return "", "", false
	}
	m := originalID.FindStringSubmatch(text)
	if len(m) < 2 {
		return "", "", false
	}
	messageID = strings.TrimSpace(m[1])

	if d := diagnostic.FindStringSubmatch(text); len(d) > 1 {
		reason = strings.TrimSpace(d[1])
	} else if a := action.FindStringSubmatch(text); len(a) > 1 {
		reason = strings.TrimSpace(a[1])
	} else {
		reason = "delivery-status"
	}
	return messageID, reason, true
}
