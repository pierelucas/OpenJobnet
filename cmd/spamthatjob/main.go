package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"os"
	"os/signal"
	"syscall"

	"github.com/pierelucas/SpamThatJob/internal/daemon"
)

// version wird beim Bau gesetzt. Ohne ldflags bleibt es "dev".
var version = "dev"

func main() {
	os.Exit(run(os.Args[1:]))
}

func run(args []string) int {
	if len(args) == 0 || args[0] != "daemon" {
		fmt.Fprintln(os.Stderr, "usage: spamthatjob daemon [--headless] [--config PATH]")
		return 2
	}

	fs := flag.NewFlagSet("daemon", flag.ContinueOnError)
	headless := fs.Bool("headless", false, "Control-UI nicht ausliefern")
	configPath := fs.String("config", "", "Pfad zur config.toml")
	if err := fs.Parse(args[1:]); err != nil {
		return 2
	}

	cfg, err := daemon.LoadConfig(*configPath)
	if err != nil {
		log.Printf("config: %v", err)
		return 1
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	d, err := daemon.New(cfg, version)
	if err != nil {
		log.Printf("init: %v", err)
		return 1
	}
	d.Headless = *headless

	if err := d.Run(ctx); err != nil {
		log.Printf("daemon: %v", err)
		return 1
	}
	return 0
}
