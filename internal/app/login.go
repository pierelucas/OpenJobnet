package app

import (
	"context"
	"errors"
	"fmt"
	"strconv"

	"github.com/pierelucas/SpamThatJob/internal/source"
	"github.com/pierelucas/SpamThatJob/internal/store"
	"github.com/pierelucas/SpamThatJob/worker"
)

// Fehler des Login-Wegs. Die App speichert nie Zugangsdaten: der Mensch
// meldet sich im VNC selbst an, das Browser-Profil hält die Sitzung.
var (
	ErrNoLogin       = errors.New("portal_needs_no_login")
	ErrNoLoginActive = errors.New("no_login_handover")
	ErrNoBrowser     = errors.New("no_browser")
	ErrHeadless      = errors.New("headless")
)

// LoginResult ist die Antwort auf Start, Weiter und Prüfen.
type LoginResult struct {
	PortalID         string `json:"portal_id"`
	BrowserProfileID int64  `json:"browser_profile_id"`
	// State: logged_in, expired, handover, still_blocked.
	State        string  `json:"state"`
	Handover     string  `json:"handover,omitempty"`
	ResumedJobs  int     `json:"resumed_jobs,omitempty"`
	ResumeRunIDs []int64 `json:"resume_run_ids,omitempty"`
}

func withLoginMarkers(req *worker.PortalOpenRequest, spec source.LoginSpec) {
	req.LoginSelectors = spec.LoginSelectors
	req.LoggedInSelector = spec.LoggedInSelector
	req.LoginURLPrefixes = spec.LoginURLPrefixes
	if req.ConsentSelector == "" {
		req.ConsentSelector = spec.ConsentRejectSelector
	}
}

func (a *App) markSession(ctx context.Context, portalID string, profileID int64, state, reason, actor string) {
	if profileID == 0 {
		return
	}
	if _, err := a.Store.SetPortalSession(ctx, portalID, profileID, state, reason, actor); err != nil {
		a.logf("portal_session %s/%d: %v", portalID, profileID, err)
	}
}

// MarkLoginExpired setzt die Sitzung auf `expired` (Erkennung im Runner).
func (a *App) MarkLoginExpired(ctx context.Context, portalID string, profileID int64, reason string) {
	a.markSession(ctx, portalID, profileID, store.SessionExpired, reason, "daemon")
}

// pauseJobForLogin: Stelle `needs_login`, Lauf `needs_login`, Sitzung
// `expired`. Nichts schlägt fehl; nach dem Login geht es weiter.
func (a *App) pauseJobForLogin(ctx context.Context, job store.Job, opt EnrichOptions, actor, reason string) (EnrichResult, error) {
	res := EnrichResult{JobID: job.ID, Status: job.Status, Channel: job.Channel}
	a.MarkLoginExpired(ctx, job.PortalID, opt.BrowserProfileID, reason)
	if err := a.Store.TransitionJob(ctx, job.ID, job.Status, "needs_login", job.Channel, "login_expired: "+reason, actor, opt.SessionID); err != nil {
		return res, err
	}
	res.Status = "needs_login"
	if opt.RunID != 0 {
		if err := a.Store.Transition(ctx, "run", opt.RunID, "running", "needs_login", "job "+strconv.FormatInt(job.ID, 10)+": login_expired", "daemon", ""); err != nil {
			a.logf("run %d: needs_login: %v", opt.RunID, err)
		}
	}
	res.Handover = "/portals"
	return res, nil
}

func (a *App) loginProvider(ctx context.Context, portalID string) (source.LoginSpec, error) {
	prov, err := a.provider(portalID)
	if err != nil {
		return source.LoginSpec{}, err
	}
	spec, ok := source.LoginOf(prov)
	if !ok {
		return spec, ErrNoLogin
	}
	// Ausgeschaltet: kein Browser, kein Handover (§4.1).
	if err := a.RequirePortalEnabled(ctx, portalID); err != nil {
		return spec, err
	}
	return spec, nil
}

// StartLogin öffnet die Login-Seite im Browser-Profil und startet den
// VNC-Handover. Ist das Profil schon angemeldet, geht es direkt weiter.
// Nur aus der UI-Sitzung aufrufen (httpapi: uiOnly).
func (a *App) StartLogin(ctx context.Context, portalID string, profileID int64, actor string) (LoginResult, error) {
	actor = normActor(actor)
	out := LoginResult{PortalID: portalID, BrowserProfileID: profileID}
	spec, err := a.loginProvider(ctx, portalID)
	if err != nil {
		return out, err
	}
	if a.Browser == nil {
		return out, ErrNoBrowser
	}
	if !a.portal.acquireLogin(profileID, portalID, actor) {
		return out, ErrBrowserBusy
	}
	st, err := a.openLoginPage(ctx, profileID, spec.URL, spec)
	if err != nil {
		a.portal.release()
		return out, err
	}
	if st.State == "working" {
		return a.finishLogin(ctx, portalID, profileID, actor, "already_logged_in")
	}
	if a.Headless || a.Handover == nil {
		_ = a.Browser.PortalClose(ctx)
		a.portal.release()
		return out, ErrHeadless
	}
	if err := a.Handover.Start(0, "login", st.Display); err != nil {
		_ = a.Browser.PortalClose(ctx)
		a.portal.release()
		return out, fmt.Errorf("handover: %w", err)
	}
	out.State, out.Handover = "handover", "/handover/0"
	return out, nil
}

func (a *App) openLoginPage(ctx context.Context, profileID int64, url string, spec source.LoginSpec) (worker.PortalStatus, error) {
	req, err := a.portalOpenRequest(ctx, profileID, url, spec.ConsentRejectSelector)
	if err != nil {
		return worker.PortalStatus{}, err
	}
	withLoginMarkers(&req, spec)
	st, err := a.Browser.PortalOpen(ctx, req)
	if err != nil {
		_ = a.Browser.PortalClose(ctx)
		return st, fmt.Errorf("browser: %s", errClass(err))
	}
	return st, nil
}

// ContinueLogin ist „Anmeldung fertig“ im Handover.
func (a *App) ContinueLogin(ctx context.Context, actor string) (LoginResult, error) {
	actor = normActor(actor)
	portalID, profileID, ok := a.portal.loginState()
	out := LoginResult{PortalID: portalID, BrowserProfileID: profileID}
	if !ok || a.Browser == nil {
		return out, ErrNoLoginActive
	}
	st, err := a.Browser.PortalContinue(ctx)
	if err != nil {
		return out, err
	}
	if st.State == "needs_human" {
		out.State = "still_blocked"
		return out, nil
	}
	return a.finishLogin(ctx, portalID, profileID, actor, "handover")
}

// CancelLogin schließt einen offenen Login-Handover ohne Änderung.
func (a *App) CancelLogin(ctx context.Context) {
	if _, _, ok := a.portal.loginState(); ok {
		a.ReleasePortal(ctx)
	}
}

// LoginActive liefert Portal und Profil eines offenen Login-Handovers.
func (a *App) LoginActive() (string, int64, bool) {
	return a.portal.loginState()
}

// finishLogin: Sitzung `logged_in`, Browser zu, wartende Stellen und Läufe
// fortsetzen. Hält den Browser beim Aufruf (Login-Modus).
func (a *App) finishLogin(ctx context.Context, portalID string, profileID int64, actor, reason string) (LoginResult, error) {
	out := LoginResult{PortalID: portalID, BrowserProfileID: profileID, State: "logged_in"}
	if a.Handover != nil {
		if id, r, _, ok := a.Handover.Active(); ok && id == 0 && r == "login" {
			a.Handover.Stop()
		}
	}
	_ = a.Browser.PortalClose(ctx)
	a.portal.release()
	if _, err := a.Store.SetPortalSession(ctx, portalID, profileID, store.SessionLoggedIn, reason, actor); err != nil {
		return out, err
	}
	n, runs, err := a.resumeAfterLogin(ctx, portalID, profileID, actor)
	out.ResumedJobs, out.ResumeRunIDs = n, runs
	return out, err
}

// resumeAfterLogin setzt `needs_login`-Stellen des Portals auf `found` und
// wartende Läufe dieses Portals und Profils auf `running`.
func (a *App) resumeAfterLogin(ctx context.Context, portalID string, profileID int64, actor string) (int, []int64, error) {
	jobs, err := a.Store.JobsByStatus(ctx, portalID, "needs_login", 10000)
	if err != nil {
		return 0, nil, err
	}
	n := 0
	for _, j := range jobs {
		if err := a.Store.TransitionJob(ctx, j.ID, "needs_login", "found", j.Channel, "login ok", actor, ""); err == nil {
			n++
		}
	}
	ids, err := a.Store.RunsWaitingForLogin(ctx, portalID, profileID)
	if err != nil {
		return n, nil, err
	}
	var resumed []int64
	for _, id := range ids {
		if err := a.Store.Transition(ctx, "run", id, "needs_login", "running", "login ok", actor, ""); err == nil {
			resumed = append(resumed, id)
		}
	}
	return n, resumed, nil
}

// CheckLogin öffnet die Prüfseite, liest nur den Zustand und schließt
// wieder. Kein Handover. Angemeldet setzt wartende Arbeit fort.
func (a *App) CheckLogin(ctx context.Context, portalID string, profileID int64, actor string) (LoginResult, error) {
	actor = normActor(actor)
	out := LoginResult{PortalID: portalID, BrowserProfileID: profileID}
	spec, err := a.loginProvider(ctx, portalID)
	if err != nil {
		return out, err
	}
	if a.Browser == nil {
		return out, ErrNoBrowser
	}
	if !a.portal.acquireLogin(profileID, portalID, actor) {
		return out, ErrBrowserBusy
	}
	st, err := a.openLoginPage(ctx, profileID, spec.CheckURL, spec)
	if err != nil {
		a.portal.release()
		return out, err
	}
	if st.State == "working" {
		return a.finishLogin(ctx, portalID, profileID, actor, "check")
	}
	_ = a.Browser.PortalClose(ctx)
	a.portal.release()
	reason := "check_" + st.Reason
	if st.Reason == "" {
		reason = "check"
	}
	if _, err := a.Store.SetPortalSession(ctx, portalID, profileID, store.SessionExpired, reason, actor); err != nil {
		return out, err
	}
	out.State = "expired"
	return out, nil
}

// LoginStatus ist die Sicht für UI, API und MCP: jedes Login-Portal mal
// jedes Browser-Profil, plus wartende Stellen und Läufe.
type LoginStatus struct {
	Sessions    []store.PortalSession `json:"sessions"`
	Expired     int                   `json:"expired"`
	WaitingJobs int                   `json:"waiting_jobs"`
	WaitingRuns int                   `json:"waiting_runs"`
	Active      *LoginResult          `json:"active,omitempty"`
}

func (a *App) LoginStatus(ctx context.Context) (LoginStatus, error) {
	var ids []string
	for _, p := range a.Sources.List() {
		if source.RequiresLogin(p) {
			ids = append(ids, p.ID())
		}
	}
	out := LoginStatus{Sessions: []store.PortalSession{}}
	if len(ids) > 0 {
		list, err := a.Store.PortalSessions(ctx, ids)
		if err != nil {
			return out, err
		}
		out.Sessions = list
	}
	for _, s := range out.Sessions {
		if s.State == store.SessionExpired {
			out.Expired++
		}
	}
	for _, id := range ids {
		jobs, err := a.Store.JobsByStatus(ctx, id, "needs_login", 10000)
		if err != nil {
			return out, err
		}
		out.WaitingJobs += len(jobs)
	}
	n, err := a.Store.CountRunsWithStatus(ctx, "needs_login")
	if err != nil {
		return out, err
	}
	out.WaitingRuns = n
	if p, prof, ok := a.portal.loginState(); ok {
		out.Active = &LoginResult{PortalID: p, BrowserProfileID: prof, State: "handover", Handover: "/handover/0"}
	}
	return out, nil
}
