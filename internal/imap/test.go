package imap

import (
	"fmt"

	"github.com/emersion/go-imap/client"
)

// TestConnection öffnet und schließt nur die Verbindung.
func TestConnection(host string, port int, username, password string) error {
	if host == "" || port == 0 {
		return fmt.Errorf("IMAP nicht konfiguriert")
	}
	c, err := client.DialTLS(fmt.Sprintf("%s:%d", host, port), nil)
	if err != nil {
		return err
	}
	defer c.Logout()
	if err := c.Login(username, password); err != nil {
		return err
	}
	return nil
}
