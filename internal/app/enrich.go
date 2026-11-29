package app

import (
	"context"
	"errors"
	"fmt"
	"strconv"
	"sync"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

var (
	// ErrBrowserBusy heißt: eine andere Stelle hält die Browser-Sitzung
	// (z. B. ein offener Handover). Die Stelle bleibt `found`.
	ErrBrowserBusy = errors.New("browser_busy")
	// ErrNoHandover heißt: für diese Stelle läuft kein Handover.
	ErrNoHandover = errors.New("no_handover")
)

// EnrichOptions steuern eine Anreicherung. Ohne Browser-Profil gibt es keinen
// Browserweg (§5.1: portal braucht ein Profil am Lauf).
type EnrichOptions struct {
	BrowserProfileID int64
	RunID            int64
	Actor            string
	SessionID        string
}

type EnrichResult struct {
	JobID    int64  `json:"job_id"`
	Status   string `json:"status"`
	Channel  string `json:"channel,omitempty"`
	Email    string `json:"email,omitempty"`
	Handover string `json:"handover,omitempty"`
	Error    string `json:"error,omitempty"`
}

// portalState merkt sich, welche Stelle die Browser-Sitzung hält.
type portalState struct {
	mu        sync.Mutex
	jobID     int64
	runID     int64
	profileID int64
	spec      source.PageSpec
	portalID  string
	actor     string
	sessionID string
	// login heißt: die Sitzung ist ein Login-Handover, keine Stelle.
	login bool
}

func (p *portalState) acquire(jobID, runID, profileID int64, portalID string, spec source.PageSpec, actor, sid string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.jobID != 0 || p.login {
		return false
	}
	p.jobID, p.runID, p.profileID, p.portalID, p.spec, p.actor, p.sessionID = jobID, runID, profileID, portalID, spec, actor, sid
	return true
}

func (p *portalState) release() {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.jobID, p.runID, p.profileID, p.portalID, p.spec, p.actor, p.sessionID = 0, 0, 0, "", source.PageSpec{}, "", ""
	p.login = false
}

// acquireLogin hält den Browser für einen Login-Handover.
func (p *portalState) acquireLogin(profileID int64, portalID, actor string) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.jobID != 0 || p.login {
		return false
	}
	p.login, p.profileID, p.portalID, p.actor = true, profileID, portalID, actor
	return true
}

// loginState liefert Portal und Profil eines offenen Login-Handovers.
func (p *portalState) loginState() (portalID string, profileID int64, ok bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.portalID, p.profileID, p.login
}

func (p *portalState) current() (jobID, runID, profileID int64, portalID string, spec source.PageSpec, actor, sid string) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.jobID, p.runID, p.profileID, p.portalID, p.spec, p.actor, p.sessionID
}

func (a *App) portalBusyWith(profileID int64) bool {
	_, _, pid, _, _, _, _ := a.portal.current()
	return pid != 0 && pid == profileID
}

// Enrichable sagt, ob eine Stelle angereichert werden darf. `needs_contact`
// darf erneut versucht werden (z. B. später mit Browser-Profil).
func Enrichable(status string) bool {
	return status == "found" || status == "needs_contact"
}

func normActor(actor string) string {
	if actor == "" {
		return "daemon"
	}
	return actor
}

func toNewContacts(cs []source.Contact) []store.NewContact {
	out := make([]store.NewContact, 0, len(cs))
	for _, c := range cs {
		out = append(out, store.NewContact{Kind: c.Kind, Value: c.Value, Source: c.Source, IsApplication: c.IsApplication})
	}
	return out
}

func (a *App) provider(portalID string) (source.Provider, error) {
	return a.Sources.Get(portalID)
}

// EnrichJobs reichert mehrere Stellen an. Ein Fehler einer Stelle hält die
// anderen nicht auf.
func (a *App) EnrichJobs(ctx context.Context, ids []int64, opt EnrichOptions) []EnrichResult {
	out := make([]EnrichResult, 0, len(ids))
	for _, id := range ids {
		res, err := a.EnrichJob(ctx, id, opt)
		if err != nil {
			res.Error = err.Error()
		}
		out = append(out, res)
	}
	return out
}

// EnrichJob ist der Weg aus §6.1 und §5.1:
//
//  1. JSON-Detail des Providers, Adressen aus dem Text (`source=api`).
//     1b. BA-Stelle ohne Bewerbungsadresse: EURES-Kontaktweg, wenn an
//     (`source=eures`, §6.4).
//  2. Keine Bewerbungsadresse, aber Browser-Profil: Worker öffnet die
//     Detailseite. Sicherheitsabfrage oder Login → Stelle und Lauf
//     `needs_human`, Handover startet. Sonst Kandidaten lesen (`source=page`).
//  3. `enriched`, dann Kanalwahl: `ready` (email/portal) oder `needs_contact`.
func (a *App) EnrichJob(ctx context.Context, jobID int64, opt EnrichOptions) (EnrichResult, error) {
	actor := normActor(opt.Actor)
	res := EnrichResult{JobID: jobID}
	job, err := a.Store.Job(ctx, jobID)
	if err != nil {
		return res, err
	}
	res.Status, res.Channel = job.Status, job.Channel
	if !Enrichable(job.Status) {
		return res, nil
	}
	prov, err := a.provider(job.PortalID)
	if err != nil {
		return res, err
	}
	if err := a.RequirePortalEnabled(ctx, job.PortalID); err != nil {
		return res, err
	}

	detail, derr := prov.Enrich(ctx, job)
	switch {
	case derr == nil:
		if err := a.Store.SaveEnrichment(ctx, jobID, detail.RawJSON, detail.ExternalURL, toNewContacts(detail.Contacts)); err != nil {
			return res, err
		}
	case errors.Is(derr, source.ErrLoginRequired):
		return a.pauseJobForLogin(ctx, job, opt, actor, "http")
	case errors.Is(derr, source.ErrNeedsHuman):
		// Kein JSON-Detail, der Browserweg entscheidet.
	default:
		// Netz- oder API-Fehler: Stelle bleibt, wie sie ist.
		return res, fmt.Errorf("detail: %w", derr)
	}

	email, _ := a.Store.ApplicationEmail(ctx, jobID)
	// BA-Stelle ohne Bewerbungsadresse im JSON: EURES-Kontaktweg (§6.4),
	// vor dem Browserweg mit Sicherheitsabfrage.
	if email == "" && derr == nil && (detail.BARefnr != "" || detail.EURESID != "") {
		a.enrichViaEURES(ctx, jobID, prov, detail)
		email, _ = a.Store.ApplicationEmail(ctx, jobID)
	}
	spec := prov.DetailPage(job)
	if email == "" && spec.URL != "" && opt.BrowserProfileID != 0 && a.Browser != nil {
		done, bres, err := a.enrichViaBrowser(ctx, job, prov, spec, opt, actor)
		if err != nil || done {
			return bres, err
		}
	}
	return a.finishEnrich(ctx, jobID, job.Status, "detail", actor, opt.SessionID)
}

// enrichViaBrowser liefert done=true, wenn die Stelle beim Menschen liegt.
func (a *App) enrichViaBrowser(ctx context.Context, job store.Job, prov source.Provider, spec source.PageSpec, opt EnrichOptions, actor string) (bool, EnrichResult, error) {
	res := EnrichResult{JobID: job.ID, Status: job.Status}
	if !a.portal.acquire(job.ID, opt.RunID, opt.BrowserProfileID, job.PortalID, spec, actor, opt.SessionID) {
		return true, res, ErrBrowserBusy
	}
	req, err := a.portalOpenRequest(ctx, opt.BrowserProfileID, spec.URL, spec.ConsentRejectSelector)
	if err != nil {
		a.portal.release()
		return true, res, err
	}
	login, needsLogin := source.LoginOf(prov)
	if needsLogin {
		withLoginMarkers(&req, login)
	}
	st, err := a.Browser.PortalOpen(ctx, req)
	if err != nil {
		// Worker fehlt oder Sitzung scheiterte: kein Browserweg, Kanalwahl
		// aus dem, was das JSON hergab.
		a.logf("enrich %d: browser: %s", job.ID, errClass(err))
		_ = a.Browser.PortalClose(ctx)
		a.portal.release()
		return false, res, nil
	}
	if st.State == "needs_human" && st.Reason == "login" && needsLogin {
		// Abgelaufene Anmeldung: kein Captcha-Handover, sondern Pause bis
		// zum Login-Handover (Ein-Klick in der UI).
		_ = a.Browser.PortalClose(ctx)
		a.portal.release()
		r, err := a.pauseJobForLogin(ctx, job, opt, actor, "dom")
		return true, r, err
	}
	if needsLogin && st.State == "working" {
		a.markSession(ctx, job.PortalID, opt.BrowserProfileID, "logged_in", "page_ok", "daemon")
	}
	if st.State == "needs_human" {
		reason := st.Reason
		if reason == "" {
			reason = "unknown"
		}
		if err := a.Store.TransitionJob(ctx, job.ID, job.Status, "needs_human", job.Channel, reason, actor, opt.SessionID); err != nil {
			_ = a.Browser.PortalClose(ctx)
			a.portal.release()
			return true, res, err
		}
		res.Status = "needs_human"
		if opt.RunID != 0 {
			if err := a.Store.Transition(ctx, "run", opt.RunID, "running", "needs_human", "job "+strconv.FormatInt(job.ID, 10)+": "+reason, "daemon", ""); err != nil {
				a.logf("run %d: needs_human: %v", opt.RunID, err)
			}
		}
		res.Handover = "/handover/" + strconv.FormatInt(job.ID, 10)
		a.startHandover(job.ID, reason, st.Display)
		return true, res, nil
	}
	a.readPageContacts(ctx, job.ID, prov, spec)
	_ = a.Browser.PortalClose(ctx)
	a.portal.release()
	return false, res, nil
}

// startHandover ruft den VNC-Start. Unter --headless gibt es keinen
// Handover; die Stelle bleibt `needs_human` (§2.1).
func (a *App) startHandover(jobID int64, reason, display string) {
	if a.Headless || a.Handover == nil {
		a.logf("handover %d: nicht verfügbar (headless=%t)", jobID, a.Headless)
		return
	}
	if err := a.Handover.Start(jobID, reason, display); err != nil {
		a.logf("handover %d: %v", jobID, err)
	}
}

func (a *App) readPageContacts(ctx context.Context, jobID int64, prov source.Provider, spec source.PageSpec) {
	cands, err := a.Browser.PortalContacts(ctx, spec.ContactSelector, spec.ContactHeading)
	if err != nil {
		a.logf("enrich %d: contacts: %s", jobID, errClass(err))
		return
	}
	in := make([]source.PageCandidate, 0, len(cands))
	for _, c := range cands {
		in = append(in, source.PageCandidate{Email: c.Email, Context: c.Context, Mailto: c.Mailto})
	}
	contacts := prov.ContactsFromPage(in)
	// Der Bewerbungshinweis im Detail-JSON gilt auch für die Seite.
	if job, err := a.Store.Job(ctx, jobID); err == nil {
		contacts = source.GateContacts(contacts, source.HintIntent(prov, job.DetailJSON))
	}
	if err := a.Store.SaveEnrichment(ctx, jobID, "", "", toNewContacts(contacts)); err != nil {
		a.logf("enrich %d: save page contacts: %v", jobID, err)
	}
}

// finishEnrich setzt `enriched` und wählt den Kanal.
func (a *App) finishEnrich(ctx context.Context, jobID int64, from, reason, actor, sid string) (EnrichResult, error) {
	res := EnrichResult{JobID: jobID, Status: from}
	if from != "enriched" {
		if err := a.Store.TransitionJob(ctx, jobID, from, "enriched", "", reason, actor, sid); err != nil {
			return res, err
		}
	}
	status, err := a.classifyEnriched(ctx, jobID, actor, sid)
	if err != nil {
		return res, err
	}
	job, _ := a.Store.Job(ctx, jobID)
	res.Status, res.Channel = status, job.Channel
	res.Email, _ = a.Store.ApplicationEmail(ctx, jobID)
	return res, nil
}

// ContinueResult ist die Antwort auf „Weiter“.
type ContinueResult struct {
	State       string `json:"state"` // cleared, still_blocked, closed
	JobStatus   string `json:"job_status,omitempty"`
	ResumeRunID int64  `json:"resume_run_id,omitempty"`
}

// ContinueHandover ist „Weiter“ (§9.3): `/portal/continue`. `cleared` liest
// die Kontakte, schließt VNC und Browser, setzt die Stelle fort und den Lauf
// wieder auf `running`. `still_blocked` lässt alles offen.
func (a *App) ContinueHandover(ctx context.Context, jobID int64, actor string) (ContinueResult, error) {
	actor = normActor(actor)
	held, runID, _, portalID, spec, _, sid := a.portal.current()
	if held == 0 || (jobID != 0 && held != jobID) || a.Browser == nil {
		return ContinueResult{}, ErrNoHandover
	}
	st, err := a.Browser.PortalContinue(ctx)
	if err != nil {
		return ContinueResult{}, err
	}
	if st.State == "needs_human" {
		return ContinueResult{State: "still_blocked"}, nil
	}
	out := ContinueResult{State: "cleared"}
	if st.State == "closed" {
		out.State = "closed"
	}
	if a.Handover != nil {
		a.Handover.Stop()
	}
	if out.State == "cleared" {
		if prov, err := a.provider(portalID); err == nil {
			a.readPageContacts(ctx, held, prov, spec)
		}
	}
	_ = a.Browser.PortalClose(ctx)
	a.portal.release()

	res, err := a.finishEnrich(ctx, held, "needs_human", "handover "+out.State, actor, sid)
	if err != nil {
		return out, err
	}
	out.JobStatus = res.Status
	if runID != 0 {
		if run, err := a.Store.Run(ctx, runID); err == nil && run.Status == "needs_human" {
			if err := a.Store.Transition(ctx, "run", runID, "needs_human", "running", "handover "+out.State, actor, ""); err == nil {
				out.ResumeRunID = runID
			}
		}
	}
	return out, nil
}

// ReleasePortal beendet eine offene Browser-Sitzung (Stopp, Reset).
// Die Stelle bleibt `needs_human`, bis jemand sie neu anstößt.
func (a *App) ReleasePortal(ctx context.Context) {
	held, _, _, _, _, _, _ := a.portal.current()
	if _, _, login := a.portal.loginState(); held == 0 && !login {
		return
	}
	if a.Handover != nil {
		a.Handover.Stop()
	}
	if a.Browser != nil {
		_ = a.Browser.PortalClose(ctx)
	}
	a.portal.release()
}

// ReleasePortalForRun gibt den Browser frei, wenn ihn dieser Lauf hält
// (Lauf gestoppt, §5.2).
func (a *App) ReleasePortalForRun(ctx context.Context, runID int64) {
	if _, held, _, _, _, _, _ := a.portal.current(); held == runID && runID != 0 {
		a.ReleasePortal(ctx)
	}
}

// PortalProfile liefert das Browser-Profil der offenen Sitzung oder 0.
func (a *App) PortalProfile() int64 {
	_, _, profile, _, _, _, _ := a.portal.current()
	return profile
}

// PortalHolder liefert die Stelle, die gerade den Browser hält, oder 0.
func (a *App) PortalHolder() int64 {
	held, _, _, _, _, _, _ := a.portal.current()
	return held
}

// errClass gibt nur die Fehlerklasse weiter (§17: kein Seiteninhalt im Log).
func errClass(err error) string {
	switch {
	case err == nil:
		return ""
	case errors.Is(err, worker.ErrUnavailable):
		return "worker_unavailable"
	case errors.Is(err, context.DeadlineExceeded):
		return "timeout"
	case errors.Is(err, context.Canceled):
		return "canceled"
	}
	return "portal_error"
}
