package daemon

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"time"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/document"
	"github.com/pierelucas/SpamThatJob/internal/handover"
	"github.com/pierelucas/SpamThatJob/internal/httpapi"
	"github.com/pierelucas/SpamThatJob/internal/imap"
	"github.com/pierelucas/SpamThatJob/internal/logging"
	mcpserver "github.com/pierelucas/SpamThatJob/internal/mcp"
	"github.com/pierelucas/SpamThatJob/internal/metrics"
	"github.com/pierelucas/SpamThatJob/internal/queue"
	"github.com/pierelucas/SpamThatJob/internal/run"
	"github.com/pierelucas/SpamThatJob/internal/secret"
	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/source/arbeitsagentur"
	"github.com/pierelucas/SpamThatJob/internal/source/eures"
	"github.com/pierelucas/SpamThatJob/internal/source/muehlenkreis"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

type Daemon struct {
	cfg      Config
	version  string
	Headless bool

	store  *store.Store
	app    *app.App
	queue  *queue.Sender
	token  string
	api    *httpapi.API
	worker *worker.Manager
}

func New(cfg Config, version string) (*Daemon, error) {
	if cfg.DataDir == "" {
		return nil, errors.New("data_dir is empty")
	}
	return &Daemon{cfg: cfg, version: version}, nil
}

// Run startet den Dienst und blockiert bis ctx endet.
func (d *Daemon) Run(ctx context.Context) error {
	if err := prepareDirs(d.cfg.DataDir); err != nil {
		return err
	}

	secretsPath := filepath.Join(d.cfg.DataDir, "secrets.json")
	if err := secret.Ensure(secretsPath); err != nil {
		return err
	}
	if _, err := secret.Load(secretsPath); err != nil {
		return err
	}

	tokenPath := filepath.Join(d.cfg.DataDir, "mcp.token")
	token, err := secret.EnsureToken(tokenPath)
	if err != nil {
		return err
	}
	d.token = token

	// Eigener Login für die Control-UI. Bestehende Installationen bekommen
	// ihn beim ersten Start nach dem Update; geloggt wird nur der Pfad.
	uiTokenPath := filepath.Join(d.cfg.DataDir, "ui.token")
	uiToken, created, err := secret.EnsureUIToken(uiTokenPath, token)
	if err != nil {
		return err
	}
	if created {
		log.Printf("UI-Token angelegt: %s (die UI nimmt den MCP-Token nicht mehr an)", uiTokenPath)
	}

	if rot, err := logging.New(filepath.Join(d.cfg.DataDir, "logs", "gateway.log"), 10<<20); err == nil {
		log.SetOutput(io.MultiWriter(os.Stdout, rot))
		defer rot.Close()
	}

	dbPath := filepath.Join(d.cfg.DataDir, "spamthatjob.db")
	st, err := store.Open(ctx, dbPath)
	if err != nil {
		return err
	}
	defer st.Close()
	d.store = st

	if err := document.PrepareFonts(d.cfg.DataDir); err != nil {
		return err
	}

	workerDir := filepath.Join(d.cfg.DataDir, "worker")
	if err := worker.Extract(workerDir); err != nil {
		return err
	}
	python := d.cfg.WorkerPython
	if python == "" {
		python = filepath.Join(d.cfg.DataDir, "worker-venv", "bin", "python")
	}
	d.worker = &worker.Manager{
		Python: python,
		Script: filepath.Join(workerDir, "spamthatjob_worker.py"),
		Token:  secret.RandomToken(),
	}
	defer d.worker.Stop()

	renderer := &document.Renderer{
		DataDir:  d.cfg.DataDir,
		FontsDir: filepath.Join(d.cfg.DataDir, "fonts"),
		Printer:  d.worker,
	}

	// Portal-Register: jeder Provider wird hier registriert und beim Start
	// nach `portals` geschrieben (§4.1).
	sources := source.NewRegistry(arbeitsagentur.New(), muehlenkreis.New())
	if err := syncPortals(ctx, st, sources); err != nil {
		return err
	}

	handoverManager := &handover.Manager{}
	defer handoverManager.Stop()

	d.app = &app.App{
		Store:       st,
		DataDir:     d.cfg.DataDir,
		SecretsPath: secretsPath,
		TokenPath:   tokenPath,
		UITokenPath: uiTokenPath,
		Renderer:    renderer,
		Sources:     sources,
		Browser:     d.worker,
		Handover:    handoverManager,
		// EURES-Kontaktweg für BA-Stellen (§6.4); schaltbar unter /portals.
		EURES:    eures.New(st),
		Headless: d.Headless,
		Log:      log.Default(),
	}

	d.queue = queue.New(st, secretsPath, nil)
	d.queue.Log = log.Default()

	poller := &imap.Poller{Store: st, SecretsPath: secretsPath, Log: log.Default()}
	go poller.Run(ctx)

	if err := d.app.Recover(ctx); err != nil {
		return fmt.Errorf("recover: %w", err)
	}

	runner := &run.Runner{
		Store:   st,
		App:     d.app,
		Sources: sources,
		Queue:   d.queue,
		Log:     log.Default(),
	}

	mcpServer := mcpserver.New(d.app, d.queue, runner, d.version)

	sampler := &metrics.Sampler{DataDir: d.cfg.DataDir, GatewayPID: os.Getpid(), WorkerPID: d.worker.PID}
	d.api = &httpapi.API{
		App:      d.app,
		Queue:    d.queue,
		Runner:   runner,
		MCP:      mcpServer.Handler(),
		Metrics:  sampler,
		Handover: handoverManager,
		Token:    d.token,
		UIToken:  uiToken,
		Version:  d.version,
		Headless: d.Headless,
	}

	// Listener sofort binden. Ein belegter Port beendet den Start, statt
	// auf einen anderen Port auszuweichen.
	ln, err := net.Listen("tcp", d.cfg.Addr())
	if err != nil {
		return fmt.Errorf("listen %s: %w", d.cfg.Addr(), err)
	}
	log.Printf("listening on http://%s (headless=%t)", ln.Addr(), d.Headless)

	srv := &http.Server{
		Handler:           d.api.Router(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	errCh := make(chan error, 1)
	go func() { errCh <- srv.Serve(ln) }()

	select {
	case <-ctx.Done():
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		return srv.Shutdown(shutdownCtx)
	case err := <-errCh:
		if errors.Is(err, http.ErrServerClosed) {
			return nil
		}
		return err
	}
}

func syncPortals(ctx context.Context, st *store.Store, reg *source.Registry) error {
	infos := reg.Infos()
	rows := make([]store.PortalInfo, 0, len(infos))
	for _, i := range infos {
		rows = append(rows, store.PortalInfo{ID: i.ID, Name: i.Name, CanSearch: i.CanSearch, CanEmail: i.CanEmail, NeedsLogin: i.NeedsLogin})
	}
	return st.SyncPortals(ctx, rows)
}

func prepareDirs(dataDir string) error {
	if err := os.MkdirAll(dataDir, 0o700); err != nil {
		return err
	}
	if err := os.Chmod(dataDir, 0o700); err != nil {
		return err
	}
	for _, dir := range []string{"artifacts", "exports", "profiles", "fonts", "logs", "tmp"} {
		p := filepath.Join(dataDir, dir)
		if err := os.MkdirAll(p, 0o700); err != nil {
			return err
		}
	}
	return nil
}
