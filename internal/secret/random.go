package secret

import (
	"crypto/rand"
	"encoding/hex"
)

// RandomToken erzeugt einen flüchtigen Bearer, etwa für den Worker.
func RandomToken() string {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		panic(err)
	}
	return hex.EncodeToString(buf)
}
