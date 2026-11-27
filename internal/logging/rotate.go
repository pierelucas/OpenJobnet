package logging

import (
	"os"
	"path/filepath"
	"sync"
)

// Rotator hält drei Dateien à 10 MB. Er schreibt nur, was der Aufrufer ihm
// gibt; keine zweite Logquelle.
type Rotator struct {
	Path string
	Max  int64

	mu   sync.Mutex
	file *os.File
	size int64
}

func New(path string, max int64) (*Rotator, error) {
	if max <= 0 {
		max = 10 << 20
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return nil, err
	}
	r := &Rotator{Path: path, Max: max}
	if err := r.open(); err != nil {
		return nil, err
	}
	return r, nil
}

func (r *Rotator) open() error {
	f, err := os.OpenFile(r.Path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return err
	}
	info, err := f.Stat()
	if err != nil {
		f.Close()
		return err
	}
	r.file = f
	r.size = info.Size()
	return nil
}

func (r *Rotator) Write(p []byte) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.size+int64(len(p)) > r.Max {
		r.rotate()
	}
	n, err := r.file.Write(p)
	r.size += int64(n)
	return n, err
}

func (r *Rotator) rotate() {
	r.file.Close()
	for i := 2; i >= 1; i-- {
		_ = os.Rename(r.Path+"."+itoa(i), r.Path+"."+itoa(i+1))
	}
	_ = os.Rename(r.Path, r.Path+".1")
	_ = r.open()
}

func (r *Rotator) Close() error {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.file != nil {
		return r.file.Close()
	}
	return nil
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var b [8]byte
	i := len(b)
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	return string(b[i:])
}
