package ui

import "github.com/pierelucas/SpamThatJob/assets"

func IconFile(name string) ([]byte, error) {
	return assets.FS.ReadFile("octicons/" + name + ".svg")
}
