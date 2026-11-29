package handover

import (
	"io"
	"net"
	"net/http"

	"github.com/gorilla/websocket"
)

var upgrader = websocket.Upgrader{
	ReadBufferSize:  32 * 1024,
	WriteBufferSize: 32 * 1024,
	// CheckOrigin bleibt beim Standard von gorilla/websocket: Origin muss zum
	// Host passen. Eine Seite auf einem anderen localhost-Port gilt für das
	// SameSite-Cookie als gleiche Site und dürfte sonst die VNC-Sitzung öffnen.
}

// Proxy vermittelt noVNC-Websocket-Frames an den lokalen RFB-Port. Es wird
// kein Bild gespeichert und keine Eingabe protokolliert.
func Proxy(w http.ResponseWriter, r *http.Request, target string) {
	up, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer up.Close()

	down, err := net.Dial("tcp", target)
	if err != nil {
		_ = up.WriteMessage(websocket.CloseMessage, websocket.FormatCloseMessage(1011, "vnc unavailable"))
		return
	}
	defer down.Close()

	done := make(chan struct{}, 2)
	go func() {
		defer func() { done <- struct{}{} }()
		for {
			mt, msg, err := up.ReadMessage()
			if err != nil {
				return
			}
			if _, err := down.Write(msg); err != nil {
				return
			}
			_ = mt
		}
	}()
	go func() {
		defer func() { done <- struct{}{} }()
		buf := make([]byte, 32*1024)
		for {
			n, err := down.Read(buf)
			if n > 0 {
				if werr := up.WriteMessage(websocket.BinaryMessage, buf[:n]); werr != nil {
					return
				}
			}
			if err != nil {
				if err != io.EOF {
					return
				}
				return
			}
		}
	}()
	<-done
}
