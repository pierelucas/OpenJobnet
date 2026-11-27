package store

import (
	"errors"
	"time"
)

var (
	ErrNotFound = errors.New("not found")
	ErrConflict = errors.New("conflict")
)

type Event struct {
	ID             int64
	At             string
	Entity         string
	EntityID       int64
	FromStatus     string
	ToStatus       string
	Reason         string
	Actor          string
	AgentSessionID string
}

func nowUTC() string {
	return time.Now().UTC().Format(time.RFC3339)
}
