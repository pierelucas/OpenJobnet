// Package templates enthält die Druckvorlagen. Sie werden in das Binary
// eingebettet und nie aus dem Netz geladen.
package templates

import "embed"

//go:embed letter/*.html cv/*.html
var FS embed.FS
