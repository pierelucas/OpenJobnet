package mcp

import (
	"context"
	"encoding/json"
	"net/http"

	sdk "github.com/modelcontextprotocol/go-sdk/mcp"

	"github.com/pierelucas/SpamThatJob/internal/app"
	"github.com/pierelucas/SpamThatJob/internal/queue"
	"github.com/pierelucas/SpamThatJob/internal/run"
	"github.com/pierelucas/SpamThatJob/internal/store"
)

const instructions = `Du bedienst SpamThatJob. Bewirb nur Stellen mit veröffentlichter Bewerbungsadresse oder über den Portal-Handover. Rate keine Adressen. Hebe kein Tageslimit an. Lies keine Zugangsdaten. Löse kein Captcha. Wenn der Status needs_human ist, nenne dem Nutzer den Pfad /handover/{id} und warte. Wenn der Status needs_login ist oder queue_status login_required meldet, bitte den Nutzer, sich unter /portals selbst anzumelden, und warte; melde dich nie selbst an und frage nie nach Zugangsdaten. Meldet ein Werkzeug portal_disabled, ist das Portal unter /portals ausgeschaltet; nur der Nutzer schaltet es ein. Full Auto kannst du nicht starten.`

type Server struct {
	App     *app.App
	Queue   *queue.Sender
	Runner  *run.Runner
	Version string
	srv     *sdk.Server
}

func New(a *app.App, q *queue.Sender, r *run.Runner, version string) *Server {
	s := &Server{App: a, Queue: q, Runner: r, Version: version}
	s.srv = sdk.NewServer(&sdk.Implementation{Name: "spamthatjob", Version: version}, &sdk.ServerOptions{
		Instructions: instructions,
	})
	s.register()
	return s
}

func (s *Server) Handler() http.Handler {
	return sdk.NewStreamableHTTPHandler(func(*http.Request) *sdk.Server { return s.srv }, nil)
}

func sessionID(req *sdk.CallToolRequest) string {
	if req == nil || req.Params == nil {
		return ""
	}
	if v, ok := req.Params.Meta["ai.opencode/sessionID"].(string); ok {
		return v
	}
	return ""
}

type jobsListIn struct {
	Status string `json:"status,omitempty" jsonschema:"Statusfilter, etwa found, ready oder needs_contact"`
	Q      string `json:"q,omitempty" jsonschema:"Suche in Titel und Firma"`
}

type jobGetIn struct {
	ID int64 `json:"id" jsonschema:"Stellen-ID"`
}

type runIn struct {
	PortalID         string `json:"portal_id" jsonschema:"Portal-ID, derzeit arbeitsagentur"`
	SearchProfileID  int64  `json:"search_profile_id" jsonschema:"ID des Suchprofils"`
	Mode             string `json:"mode" jsonschema:"search oder generate"`
	BrowserProfileID int64  `json:"browser_profile_id,omitempty" jsonschema:"optional: Browser-Profil für die Detailseite"`
}

type enrichIn struct {
	IDs              []int64 `json:"ids" jsonschema:"Stellen-IDs, höchstens 100"`
	BrowserProfileID int64   `json:"browser_profile_id,omitempty" jsonschema:"optional: Browser-Profil für die Detailseite"`
}

type enrichOut struct {
	Results []app.EnrichResult `json:"results"`
}

type idsIn struct {
	IDs []int64 `json:"ids" jsonschema:"Stellen-IDs"`
}

type enqueueIn struct {
	IDs           []int64 `json:"ids" jsonschema:"Stellen-IDs"`
	SMTPAccountID int64   `json:"smtp_account_id" jsonschema:"Mailkonto"`
}

type accountIn struct {
	SMTPAccountID int64 `json:"smtp_account_id,omitempty" jsonschema:"Mailkonto, 0 wählt das erste"`
}

type idIn struct {
	ID int64 `json:"id" jsonschema:"ID"`
}

type emptyIn struct{}

type jobsOut struct {
	Jobs []store.JobRow `json:"jobs"`
}

type jobOut struct {
	Job      store.Job       `json:"job"`
	Contacts []store.Contact `json:"contacts"`
}

type okOut struct {
	OK bool `json:"ok"`
}

type runOut struct {
	RunID int64 `json:"run_id"`
}

type generateResult struct {
	JobID         int64  `json:"job_id"`
	ApplicationID int64  `json:"application_id,omitempty"`
	Error         string `json:"error,omitempty"`
}

type generateOut struct {
	Results []generateResult `json:"results"`
}

type enqueueOut struct {
	Results []app.EnqueueResult `json:"results"`
}

type queueStatusOut struct {
	Queued    int    `json:"queued"`
	SentToday int    `json:"sent_today"`
	Cap       int    `json:"cap"`
	ActiveRun int64  `json:"active_run,omitempty"`
	RunStatus string `json:"run_status,omitempty"`
	Handover  string `json:"handover,omitempty"`
	CanSend   bool   `json:"agent_may_send"`
	// Login: abgelaufene oder fehlende Portal-Anmeldungen. Der Agent meldet
	// sich nie selbst an; er nennt dem Nutzer LoginPath.
	LoginRequired []loginOut `json:"login_required,omitempty"`
	LoginPath     string     `json:"login_path,omitempty"`
	WaitingJobs   int        `json:"jobs_waiting_for_login,omitempty"`
	WaitingRuns   int        `json:"runs_waiting_for_login,omitempty"`
	// PortalsDisabled: ausgeschaltete Portale; nur der Nutzer schaltet ein.
	PortalsDisabled []string `json:"portals_disabled,omitempty"`
	// EURES: Zustand des Kontaktwegs für BA-Stellen (§6.4), ohne Stellendaten.
	EURES *app.EURESStatus `json:"eures,omitempty"`
}

type loginOut struct {
	PortalID         string `json:"portal_id"`
	BrowserProfileID int64  `json:"browser_profile_id"`
	State            string `json:"state"`
	CheckedAt        string `json:"checked_at,omitempty"`
}

type settingsOut struct {
	Settings     map[string]string `json:"settings"`
	AgentMaySend bool              `json:"agent_may_send"`
}

func (s *Server) register() {
	sdk.AddTool(s.srv, &sdk.Tool{Name: "jobs_list", Description: "Listet Stellen mit Filter."},
		func(ctx context.Context, req *sdk.CallToolRequest, in jobsListIn) (*sdk.CallToolResult, jobsOut, error) {
			list, err := s.App.Store.Jobs(ctx, in.Status, in.Q)
			return nil, jobsOut{Jobs: list}, err
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "job_get", Description: "Eine Stelle mit Kontakten."},
		func(ctx context.Context, req *sdk.CallToolRequest, in jobGetIn) (*sdk.CallToolResult, jobOut, error) {
			job, err := s.App.Store.Job(ctx, in.ID)
			if err != nil {
				return nil, jobOut{}, err
			}
			contacts, _ := s.App.Store.Contacts(ctx, in.ID)
			return nil, jobOut{Job: job, Contacts: contacts}, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "search_run", Description: "Startet Suche oder Suche mit Erzeugen. Nie Full Auto."},
		func(ctx context.Context, req *sdk.CallToolRequest, in runIn) (*sdk.CallToolResult, runOut, error) {
			if in.Mode != "search" && in.Mode != "generate" {
				return nil, runOut{}, errText("mode muss search oder generate sein")
			}
			portal, err := s.App.RunPortal(ctx, in.PortalID, in.SearchProfileID)
			if err != nil {
				return nil, runOut{}, err
			}
			id, err := s.App.Store.CreateRun(ctx, portal, in.SearchProfileID, in.Mode, 0, in.BrowserProfileID)
			if err != nil {
				return nil, runOut{}, err
			}
			if s.Runner != nil {
				go func() { _ = s.Runner.Execute(context.Background(), id) }()
			}
			return nil, runOut{RunID: id}, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "jobs_enrich", Description: "Reichert Stellen über die Detailseite an. Ohne veröffentlichte Adresse bleibt die Stelle needs_contact; bei needs_human nenne den Handover-Pfad."},
		func(ctx context.Context, req *sdk.CallToolRequest, in enrichIn) (*sdk.CallToolResult, enrichOut, error) {
			if len(in.IDs) == 0 || len(in.IDs) > 100 {
				return nil, enrichOut{}, errText("1 bis 100 IDs")
			}
			res := s.App.EnrichJobs(ctx, in.IDs, app.EnrichOptions{BrowserProfileID: in.BrowserProfileID, Actor: "agent", SessionID: sessionID(req)})
			return nil, enrichOut{Results: res}, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "drafts_generate", Description: "Erzeugt Entwürfe, sendet nicht."},
		func(ctx context.Context, req *sdk.CallToolRequest, in idsIn) (*sdk.CallToolResult, generateOut, error) {
			out := generateOut{}
			sid := sessionID(req)
			for _, id := range in.IDs {
				appID, err := s.App.Generate(ctx, id, "agent", sid)
				r := generateResult{JobID: id, ApplicationID: appID}
				if err != nil {
					r.Error = err.Error()
				}
				out.Results = append(out.Results, r)
			}
			return nil, out, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "queue_add", Description: "Reiht vorhandene Entwürfe ein. Dedup und Limit gelten."},
		func(ctx context.Context, req *sdk.CallToolRequest, in enqueueIn) (*sdk.CallToolResult, enqueueOut, error) {
			res, err := s.App.Enqueue(ctx, in.IDs, in.SMTPAccountID, "agent", sessionID(req))
			return nil, enqueueOut{Results: res}, err
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "queue_status", Description: "Queue, Tageslimit, aktiver Lauf, Handover und abgelaufene Portal-Anmeldungen (login_required)."},
		func(ctx context.Context, req *sdk.CallToolRequest, in accountIn) (*sdk.CallToolResult, queueStatusOut, error) {
			accountID := in.SMTPAccountID
			if accountID == 0 {
				if accs, err := s.App.Accounts(ctx); err == nil && len(accs) > 0 {
					accountID = accs[0].ID
				}
			}
			out := queueStatusOut{}
			if accountID != 0 {
				st, err := s.App.QueueStatus(ctx, accountID)
				if err != nil {
					return nil, out, err
				}
				out.Queued, out.SentToday, out.Cap = st.Queued, st.SentToday, st.Cap
			}
			if run, ok, err := s.App.Store.ActiveRun(ctx); err == nil && ok {
				out.ActiveRun = run.ID
				out.RunStatus = run.Status
				if job := s.App.PortalHolder(); run.Status == "needs_human" && job != 0 {
					out.Handover = "/handover/" + itoa(job)
				}
			}
			out.CanSend, _ = s.App.AgentMaySend(ctx)
			if list, err := s.App.PortalList(ctx); err == nil {
				for _, p := range list {
					if on, _ := p["enabled"].(bool); !on {
						id, _ := p["id"].(string)
						out.PortalsDisabled = append(out.PortalsDisabled, id)
					}
				}
			}
			if st := s.App.EURESState(ctx); st.Available {
				out.EURES = &st
			}
			if ls, err := s.App.LoginStatus(ctx); err == nil {
				for _, ps := range ls.Sessions {
					if ps.State == "expired" {
						out.LoginRequired = append(out.LoginRequired, loginOut{PortalID: ps.PortalID, BrowserProfileID: ps.BrowserProfileID, State: ps.State, CheckedAt: ps.CheckedAt})
					}
				}
				out.WaitingJobs, out.WaitingRuns = ls.WaitingJobs, ls.WaitingRuns
				if len(out.LoginRequired) > 0 || ls.WaitingJobs > 0 || ls.WaitingRuns > 0 {
					out.LoginPath = "/portals"
				}
			}
			return nil, out, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "queue_pause", Description: "Pausiert den aktiven Lauf."},
		func(ctx context.Context, req *sdk.CallToolRequest, in emptyIn) (*sdk.CallToolResult, okOut, error) {
			return s.transitionActive(ctx, "running", "paused")
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "queue_resume", Description: "Setzt den aktiven Lauf fort."},
		func(ctx context.Context, req *sdk.CallToolRequest, in emptyIn) (*sdk.CallToolResult, okOut, error) {
			res, out, err := s.transitionActive(ctx, "paused", "running")
			if err == nil && s.Runner != nil {
				if run, ok, _ := s.App.Store.ActiveRun(ctx); ok {
					go func() { _ = s.Runner.Execute(context.Background(), run.ID) }()
				}
			}
			return res, out, err
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "worker_start", Description: "Sendet bereits eingereihte Bewerbungen, wenn die Policy es erlaubt."},
		func(ctx context.Context, req *sdk.CallToolRequest, in accountIn) (*sdk.CallToolResult, okOut, error) {
			allowed, err := s.App.AgentMaySend(ctx)
			if err != nil {
				return nil, okOut{}, err
			}
			if !allowed {
				return nil, okOut{}, errText("agent_may_send ist aus")
			}
			if s.Queue == nil {
				return nil, okOut{}, errText("queue nicht gestartet")
			}
			accountID := in.SMTPAccountID
			if accountID == 0 {
				if accs, err := s.App.Accounts(ctx); err == nil && len(accs) > 0 {
					accountID = accs[0].ID
				}
			}
			if accountID == 0 {
				return nil, okOut{}, errText("kein Mailkonto")
			}
			_, err = s.Queue.SendOnce(ctx, accountID)
			return nil, okOut{OK: err == nil}, err
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "settings_get", Description: "Einstellungen ohne Geheimnisse."},
		func(ctx context.Context, req *sdk.CallToolRequest, in emptyIn) (*sdk.CallToolResult, settingsOut, error) {
			settings, err := s.App.Settings(ctx)
			if err != nil {
				return nil, settingsOut{}, err
			}
			agent, _ := s.App.AgentMaySend(ctx)
			return nil, settingsOut{Settings: settings, AgentMaySend: agent}, nil
		})

	sdk.AddTool(s.srv, &sdk.Tool{Name: "queue_remove", Description: "Nimmt eine eingereihte Bewerbung wieder aus der Queue."},
		func(ctx context.Context, req *sdk.CallToolRequest, in idIn) (*sdk.CallToolResult, okOut, error) {
			if err := s.App.Store.Unqueue(ctx, in.ID); err != nil {
				return nil, okOut{}, err
			}
			return nil, okOut{OK: true}, nil
		})
}

func (s *Server) transitionActive(ctx context.Context, from, to string) (*sdk.CallToolResult, okOut, error) {
	run, ok, err := s.App.Store.ActiveRun(ctx)
	if err != nil {
		return nil, okOut{}, err
	}
	if !ok {
		return nil, okOut{}, errText("kein aktiver Lauf")
	}
	if to == "running" {
		// Ausgeschaltetes Portal: kein Fortsetzen (§4.1).
		if err := s.App.RequirePortalEnabled(ctx, run.PortalID); err != nil {
			return nil, okOut{}, err
		}
	}
	if err := s.App.Transition(ctx, "run", run.ID, from, to, "agent", "agent", ""); err != nil {
		return nil, okOut{}, err
	}
	if to == "stopped" {
		s.App.ReleasePortalForRun(ctx, run.ID)
	}
	return nil, okOut{OK: true}, nil
}

type textError string

func (e textError) Error() string { return string(e) }
func errText(s string) error      { return textError(s) }
func itoa(v int64) string {
	b, _ := json.Marshal(v)
	return string(b)
}
