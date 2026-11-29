// Package assets bündelt die statischen Dateien, die der Daemon ausliefert.
package assets

import "embed"

//go:embed primer/primer.css primer/components.css octicons/*.svg fonts/*.ttf novnc
var FS embed.FS
