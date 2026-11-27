package imap

import "testing"

const dsn = `From: Mail Delivery System <MAILER-DAEMON@example.com>
To: ich@example.com
Subject: Undelivered Mail Returned to Sender
MIME-Version: 1.0
Content-Type: multipart/report; report-type=delivery-status;
	boundary="XYZ"

--XYZ
Content-Type: text/plain

Mail delivery failed.
--XYZ
Content-Type: message/delivery-status

Reporting-MTA: dns; mx.example.com
Original-Message-ID: <abc123@example.com>

Final-Recipient: rfc822; hr@example.com
Action: failed
Status: 5.1.1
Diagnostic-Code: smtp; 550 5.1.1 user unknown
--XYZ--
`

func TestParseDSN(t *testing.T) {
	id, reason, ok := ParseDSN([]byte(dsn))
	if !ok {
		t.Fatal("dsn not recognized")
	}
	if id != "abc123@example.com" {
		t.Fatalf("id = %q", id)
	}
	if reason != "smtp; 550 5.1.1 user unknown" {
		t.Fatalf("reason = %q", reason)
	}
}

func TestParseDSNRejectsNormalMail(t *testing.T) {
	raw := "Subject: Hallo\nContent-Type: text/plain\n\nKein DSN."
	if _, _, ok := ParseDSN([]byte(raw)); ok {
		t.Fatal("normal mail was treated as DSN")
	}
}
