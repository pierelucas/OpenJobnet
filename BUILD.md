# SpamThatJob — Build

Verbindlich ist [ARCHITECTURE.md](ARCHITECTURE.md). Dieses Dokument sagt nur, wie gebaut wird. Keine Entscheidung dort erneut öffnen. `legacy/` nicht lesen, nicht importieren, nicht reparieren.

Ein Schritt ist fertig, wenn seine Tests grün sind und die genannten §19-Punkte halten. Der nächste Schritt lockert keinen früheren.

## Sperren

- Modul `github.com/pierelucas/SpamThatJob`. Go 1.26 als Sprachstand, Toolchain go1.27.4 (GO-2026-6859 in net/http behoben). Router `net/http.ServeMux`. Kein Gin, Echo, Tauri, SPA, Resend, Brevo, Typst, Keyring, `camoufox-js`.
- Einziger DB-Schreiber: `internal/store.Store`, eine `*sql.DB`, WAL, `busy_timeout=5000`, FK an. Nicht exportieren. Kein zweites `sql.Open` auf `spamthatjob.db`.
- Statuswechsel nur über `internal/app.Transition`. Schreibt `events` in derselben Transaktion. Kein rohes `UPDATE … status` außerhalb.
- Geschäftslogik nur in `internal/app`. `internal/httpapi` und `internal/mcp` rufen sie auf und bilden Körper ab. Nichts anderes.
- Geheimnisse nur `internal/secret`. GET-Antworten und Logs ohne Passwort, Bearer, Cookie, Brieftext, Handover-Eingabe.
- SMTP-Client: `github.com/wneessen/go-mail`. IMAP: `github.com/emersion/go-imap`. Kein SES-Typ anlegen.
- Worker spricht HTTP, nicht stdin-RPC. Nur `/render` bis Schritt 6. `page.pdf` darf im Worker nicht vorkommen.
- UI: `html/template`, `embed`, Primer CSS. JS nur noVNC, Metrics-Poll, Farbmodus-Cookie, Bestätigungen. Kein `@primer/react`, kein CDN.
- Konflikt in der Spec: Handover-Seite ist `/handover/{job_id}` (§12), nicht zusätzlich `/handover/{id}/view`. Websocket bleibt `/handover/{job_id}/ws`.
- Subcommand nur `spamthatjob daemon [--headless]`. Kein CLI, das SQLite öffnet.
- Token nie auf stdout oder in Log. Login-Form nimmt den Inhalt von `mcp.token` entgegen.

## Tests

`go test ./...` ohne Netz, ohne Camoufox, ohne Display. SMTP über `github.com/emersion/go-smtp` nur in `_test.go`. Worker-Druck: `python -m pytest worker`. Camoufox-Tests hinter `pytest -m portal`, nicht in der Default-Suite.

Datenwurzel der Tests: `t.TempDir()`, nie `~/.local/share/spamthatjob`.

## 1. Daemon, Speicher, Health

Dateien:

- `go.mod`, `cmd/spamthatjob/main.go`
- `internal/daemon/daemon.go`
- `internal/store/store.go`, `internal/store/schema.sql`
- `internal/secret/secret.go`
- `internal/httpapi/auth.go`, `internal/httpapi/health.go`
- `internal/app/app.go` (leer außer `Transition` und Health-Abfrage)
- `config.example.toml`
- `.gitignore`: `/worker/.venv/`

`schema.sql` bildet ARCHITECTURE §4 vollständig ab, inklusive Index `dedup(key_kind, key_value, applied_at)` und Teilindex oder Transaktionsprüfung „höchstens eine `contacts.is_application=1` pro Stelle“ und „höchstens ein Lauf nicht `stopped`“. Upsert `portals` (`arbeitsagentur`, Suche ja, E-Mail ja, Login ja, enabled 1) und `letter_templates` (`din5008-a`, `din5008-b`, `plain`) und Regel `standard` (de, 2500, Anrede leer, Abschnitte Bezug/Eignung/Schluss, `forbid_invented_facts=1`) und `settings`-Voreinstellungen aus §4.12.

Start: Config lesen, Datenwurzel 0700 anlegen, `secrets.json` 0600 anlegen falls fehlend, Modus ≠ 0600 → Exit 1, Token 32 Byte hex 0600, Fonts kopieren sobald `assets/fonts/` existiert. Listener `bind:port`. Belegt → Exit ≠ 0, kein zweiter Port. `--headless` merken, noch ohne UI.

`GET /api/health` mit Bearer: `{"ok":true,"version":"<git oder dev>","worker":false}`. Ohne Bearer 401 `{"error":"unauthorized"}`.

`internal/store/legacy_test.go`: Repo nach `legacy/config` und `wwwarbeitsagentur` in `*.go`, `worker/`, `templates/`, `prompts/` durchsuchen, Treffer fail. `legacy/` selbst ausnehmen.

Fertig: §19 Punkte Legacy-String, Port belegt, Secrets-Modus, Health unter `--headless`.

## 2. Login, Dokumente, Druck

Dateien:

- `internal/httpapi/ui.go`, `internal/ui/templates/*.html`, `internal/ui/layout.html`
- `assets/primer/primer.css`, `assets/primer/VERSION`
- `assets/octicons/*.svg`
- `internal/document/render.go`, `internal/document/llm.go`
- `internal/app/settings.go`, `internal/app/documents.go`
- `templates/letter/din5008-a.html`, `din5008-b.html`, `plain.html`, `templates/cv/default.html`
- `prompts/cover-letter.md`
- `assets/fonts/LiberationSans-{Regular,Bold,Italic,BoldItalic}.ttf` aus liberation-fonts 2.1.5, OFL
- `worker/print.py`, `worker/spamthatjob_worker.py`, `worker/requirements.txt`, `worker/test_print.py`

Worker dieser Stufe: nur `POST /render`. Body `{html_path, pdf_path, fonts_dir}`. WeasyPrint, A4, `@font-face` nur aus `fonts_dir`. Enthält das HTML `http:`, `https:`, `<script`, `<iframe` → 400, kein PDF. Prozessliste während des Aufrufs ohne `camoufox`. `requirements.txt` pinnt `weasyprint` exakt. Camoufox noch nicht installieren.

Daemon startet den Worker wie §9.1, aber das Binary ist dieser Rumpf. `READY`-Zeile lesen, Token setzen, bei Exit neu starten mit Backoff, nicht parallel.

Primer einmalig vendorn, dann `node_modules` und `package.json` löschen. Commit nur die genannten Dateien.

```
npm pack @primer/css@22.3.3
npm pack @primer/octicons@19.43.0
```

Aus dem CSS-Paket `dist/primer.css` nach `assets/primer/primer.css`. `VERSION` enthält die zwei Versionszeilen. Aus Octicons nur diese SVG nach `assets/octicons/`: `home`, `search`, `mail`, `file`, `gear`, `browser`, `server`, `alert`, `check`, `x`, `play`, `pause`, `stop`, `trash`, `download`, `person`, `book`. Keine weiteren Icons, kein React-Entry.

`layout.html` bindet `/assets/primer.css` per `embed` ein. `<html lang="de" data-color-mode="light" data-light-theme="light" data-dark-theme="dark">`. Kopfschalter schreibt Cookie `stj_color_mode` und setzt das Attribut, ohne Reload-Pflicht. Shell ist `UnderlineNav` plus `Pagehead`. Eine `btn-primary` pro Seite. Markup und Statusfarben exakt ARCHITECTURE §12.1. Eigene CSS-Datei nur `internal/ui/handover.css` für die noVNC-Höhe.

UI-Login: `POST /login` mit dem UI-Token aus `ui.token` (nicht dem Bearer) setzt Cookie `stj_ui` mit einer Sitzungs-ID (HttpOnly, SameSite=Strict, Secure unter TLS), siehe ARCHITECTURE §3. Seiten aus §12 außer Handover und System: Gerüst mit Laufstatus-Leiste (noch „kein Lauf“).

Implementieren, exakt §13, ohne Zusatzfelder:

- `PUT /api/settings/sender`, `PUT /api/settings/llm`, `PUT /api/settings/llm-key` (kein Echo)
- `POST /api/cv` multipart, PDF, max 10 MB, `attachment_source=original`
- `PUT /api/cv/{id}` setzt `structured_json` und `attachment_source=rendered`, druckt sofort
- `POST /api/cv/{id}/use-original` nur wenn `original_path` gesetzt
- CRUD `/api/samples`, `/api/rules`. `forbid_invented_facts` immer 1, Feld fehlt im Formular
- `PUT /api/settings` aktive Template-ID. Wechsel druckt die letzte Vorschau neu und ruft `llm.go` nicht auf

`internal/document/llm.go` existiert, wird hier nicht aufgerufen. Aufruf erst Schritt 5.

Vorschau `GET /documents/letters/preview.pdf` und CV-Vorschau sind das Artifact-PDF. SHA256 speichern. Template-CSS trägt die DIN-Geometrie, Go nicht.

409 `sender_incomplete` wenn Name, Straße, PLZ, Ort, E-Mail oder Ort-der-Datumszeile leer. 409 `cv_missing` wenn erzeugt werden soll und `active_cv_id` NULL ist. Erzeugen selbst kommt in Schritt 5. Hier den Check als Funktion `app.RequireReadyToDraft` anlegen und von der Vorschau des Briefs nicht verlangen.

Test: Templates und Go ohne `unpkg.com`, `jsdelivr`, `@primer/react`. Jede Seite enthält `data-color-mode` und `primer.css`. Brief-Templates enthalten keine Klasse `btn` oder `flash`.

Fertig: §19 Vorschau-SHA, Formwechsel ohne LLM, `page.pdf` abwesend, 409 Absender, WeasyPrint startet kein Camoufox, Primer-Klassen und kein CDN.

## 3. SMTP, Claim, Queue

Dateien:

- `internal/mail/smtp.go` (`SmtpSender`)
- `internal/queue/sender.go`
- `internal/app/account.go`, `internal/app/queue.go`
- `internal/httpapi/accounts.go`

`SmtpSender.Send` nutzt das übergebene `MessageID` als Message-Id-Header, hängt genau `Anschreiben.pdf` und `Lebenslauf.pdf` an, Textkörper ein Satz Verweis auf die Anhänge, nicht `body_html`. Ein globales Mutex in `sender.go`. Claim-SQL wörtlich ARCHITECTURE §7.3. `rows_affected != 1` → nicht senden. Ablehnung vor Accept → `failed`, kein Dedup. Fehlende Datei zur Claim-Zeit → `failed`, nicht zurück nach `drafted`.

Limit: Zähler `sent`+`uncertain` mit `claimed_at` am lokalen Tag. `>= daily_cap` → nicht claimen. Intervall `min_interval_seconds` (API lehnt < 20 ab) plus `rand` 0–15 s. Postfachtyp-Vorschläge als Tabelle in `internal/mail/caps.go`, von der UI beim Typwechsel gefüllt, Handwert bleibt bis zum erneuten Typwechsel.

Neustart: `store.Recover` setzt nicht-`stopped` Läufe auf `paused`, `sending` auf `uncertain`, schreibt Dedup für diese Zeile, sendet nicht.

Routen: CRUD `/api/accounts` ohne Passwort, `PUT /api/accounts/{id}/secret`, `POST /api/accounts/{id}/test` (connect, quit, keine Mail), `POST /api/jobs/enqueue`, Pause/Stop/Cancel aus §5.4. Stop setzt `queued` des Laufs auf `drafted`. Cancel vor Claim → `cancelled`. Cancel nach Claim → `uncertain`.

Test: falscher Server hält `Send` offen, zweiter Claim blockiert bis der erste zurück ist. 30er-Limit, 31. Claim findet nicht statt. Kill nach Commit des Claims und vor SMTP-Abschluss, Neustart, Status `uncertain`, kein zweites DATA.

Fertig: §19 Claim, Limit, kein Überlapp, zwei Anhangsnamen, Körper ≠ Brief.

## 4. IMAP, Bounce, Neusendung

Dateien: `internal/imap/poll.go`, `internal/app/resend.go`.

Poll alle 5 Minuten, nur INBOX, nur ungelesene `multipart/report` / `message/delivery-status`. Zuordnung über `message_id`. Treffer `sent` → `bounced`, Diagnose in `error`. Keine Anhänge speichern, keine anderen Mails an die API geben. Konto ohne IMAP: UI-Hinweis, Poller überspringt es. `POST /api/accounts/{id}/test-imap` analog SMTP.

`POST /api/applications/{id}/resend` nur mit Cookie. MCP-Bearer → 403. Legt `attempt+1` an, `manual_resend=1`, druckt neu, reiht ein, schreibt neue Dedup-Zeilen. Full Auto ruft diese Funktion nicht.

Fertig: §19 Resend-403. Ein Fixture-DSN setzt `bounced`.

## 5. Suche, Dedup, Erzeugen

Dateien:

- `internal/source/source.go`
- `internal/source/arbeitsagentur/search.go`, `detail.go`
- `internal/run/run.go`
- `internal/app/dedup.go`, `internal/app/generate.go`
- `internal/httpapi/runs.go`, `jobs.go`

Suche: URL, Header und Mapping aus ARCHITECTURE §6.1. Keine Cookies. `page` von 1 bis `max_pages`. Insert bei neuer `external_id`, sonst nur `raw_json` und `updated_at`. Ein Lauf gleichzeitig, Insert-Konflikt → 409.

Detail-Pfad: einmal live gegen die öffentliche API ermitteln, Konstante in `detail.go` mit Kommentar der Beobachtung. Kein Pfad aus `legacy/`. Keine Bewerbungsadresse im JSON → Stelle bleibt `found`, Enrich über den Worker kommt in Schritt 6. Bis dahin kein geratenes `email`.

Kanalwahl und Dedup exakt §5.1 und §11. Prüfen vor Generate und noch einmal in der Claim-Transaktion. Treffer → `blocked`, keine `applications`-Zeile. Löschen einer Bewerbung löscht Artifacts und `events`, setzt `dedup.application_id` NULL, löscht die Dedup-Zeile nicht.

`generate.go`: `RequireReadyToDraft`, Dedup, LLM ein Versuch 60 s, JSON-Schema §8.2, Tags und Länge prüfen, sonst `failed`. Prompt-Eingaben nur die in §8.3. Dann `/render`, beide Artifacts, dann `drafted` in einer Transaktion. Fehlt eine Datei, nicht `drafted`.

Modi: `search` und `generate` starten per `POST /api/runs`. `full_auto` aus der UI ebenfalls, sendet nur `email` + `drafted` + Dedup frei + Limit. `portal` nicht an `needs_human` vorbei. MCP-Bearer + `full_auto` → 403 `agent_cannot_arm_send` (Handler jetzt, MCP in Schritt 7 nutzt ihn).

Manuelles `POST /api/jobs/generate` und `POST /api/jobs/enqueue` auf vorhandenen IDs, unabhängig vom Modus.

Fertig: §19 Dedup überlebt Löschen, 403 Full Auto mit Bearer, 409 Absender und fehlender CV, Portalliste nur `arbeitsagentur`.

## 6. Worker, Portal, Handover

Dateien:

- `worker/portal.py`
- `internal/handover/vnc.go`, `internal/handover/proxy.go`
- `assets/novnc/` — noVNC 1.5.0 `core/rfb.js` plus von ihm verlangte Dateien, nichts sonst
- UI `/handover/{job_id}`

`requirements.txt` pinnt `camoufox` und die von dieser Version verlangte `playwright`. Aufruf exakt §9.1: `AsyncCamoufox`, `persistent_context`, `headless="virtual"` immer, Locale/Timezone/Humanize/Proxy aus dem Profil. Kein `python -m camoufox server`. Kein zweites `/portal/open`. `flock` auf `{profile}/.lock`.

Der Worker setzt `DISPLAY` selbst und gibt ihn nur in der Daemon-Antwort von `/portal/status` zurück, nicht in Logs, nicht in MCP, nicht in `/api/jobs`. Der Daemon startet kein zweites Xvfb. Bei `needs_human` startet er `x11vnc -display {DISPLAY} -localhost -rfbport {ephemeral} -nopw -once` und beendet ihn bei `cleared`, Stop, oder Daemon-Exit. Port nur im Daemon-Speicher.

Erlaubte Worker-Aktionen §9.2. Passwortfeld, zweiter Faktor, Captcha → sofort `needs_human` mit Grund `login` oder `captcha`. Kein OCR, kein Koordinatenklick, kein Screenshot an den Daemon.

UI bettet noVNC auf `/handover/{job_id}/ws`. Websocket nur mit gültiger UI-Sitzung (`stj_ui`). MCP-Bearer → 401. Eingaben nicht loggen. „Weiter“ → `POST /portal/continue`. `still_blocked` lässt VNC offen. E-Mail-Sender wartet nicht auf die Profilsperre.

`POST /api/browser/reset` mit exakt `PROFIL LOESCHEN`: Worker beenden, Verzeichnis löschen, sonst nichts.

Enrich nutzt jetzt den Worker, wenn JSON keine Bewerbungsadresse hat. Adresse nur übernehmen, wenn sie als Bewerbungskontakt auf der Seite steht.

Fertig: §19 Handover-Cookie, VNC nur loopback und danach zu, Reset nur Profil, kein Screenshot in späteren MCP-Objekten. Default-`pytest` weiter ohne Camoufox.

## 7. MCP

Dateien: `internal/mcp/server.go`.

SDK `github.com/modelcontextprotocol/go-sdk/mcp`, Streamable HTTP auf `/mcp`, klassischer `initialize`. Servername `spamthatjob`. Anweisung wörtlich ARCHITECTURE §15. Session-Id aus `_meta["ai.opencode/sessionID"]` an `Transition` durchreichen, nicht zur Auth nutzen.

Werkzeuge 1:1 auf `internal/app`, Namen exakt §15. Keine weiteren Tools. `search_run` lehnt `full_auto` ab. `worker_start` bei `agent_may_send=0` ist Tool-Fehler. `settings_get` ohne Geheimnisse, mit Limit und Rest. Resources `job://{id}`, `application://{id}`, `raw_json` über 32 KB abschneiden und markieren.

`PUT /api/settings/agent-send` hier anbinden, Voreinstellung 0.

Fertig: §19 `worker_start` aus, Full-Auto-403, Resend-403, `job_get` ohne Cookie und ohne Screenshot. `--headless`: `/` 404, Health 200, MCP-Handshake erfolgreich.

## 8. Platte, Last, Export, Feinschliff

Dateien: `internal/metrics/metrics.go`, `internal/app/export.go`, UI `/system`.

`GET /api/storage` Cache 30 s, Kategorien §14, nur Datenwurzel. `GET /api/metrics` jede Sekunde, Form exakt §14, Linux `/proc/stat`, `/proc/meminfo`, `statfs`, `/proc/{pid}/status`. UI pollt alle 2 s.

Export: `{data}/exports/{utc}.zip`, `applications.csv` plus beide PDFs. `GET /exports/{name}` nur Cookie, `path.Clean` muss unter `exports/` bleiben. Löschen der ZIP löscht keine Bewerbung.

Logs §17: Rotation 10 MB, drei Dateien. Test schreibt eine erfolgreiche Claim-Strecke gegen den Test-SMTP und prüft, dass `gateway.log` weder Brieftext noch Passwort enthält.

UI-Abschluss: jede Seite aus §12 hat eine primäre `btn-primary`, Laufstatus, `flash-warn` mit Handover-Link wenn `needs_human`. Leere Listen `blankslate`. Löschen über `<dialog>`, nicht `window.confirm`. Keine Felder für WebGL, Fingerabdruck, Captcha-Parameter, Resend, Brevo. Postfach-Hinweistexte aus `internal/mail/caps.go`. Token-Pfad anzeigen, Token nicht. OpenCode-Snippet aus §3 kopierbar, mit `{env:SPAMTHATJOB_MCP_TOKEN}`. Keine zweite Farb- oder Schriftpalette.

`config.example.toml` exakt §16. README um einen Satz auf dieses Dokument ergänzen, sonst nichts an der Architektur ändern.

Fertig: restliche §19-Punkte, insbesondere Log-Reinheit, Portalliste, UI-Felder, Headless-Matrix.

## Nicht bauen

SES, Resend, Brevo, zweites Portal, Mail-Client, PDF-Editor, Nutzer-CSS, Fingerabdruck-Felder, Captcha-Löser, zusammengefügte PDF, parallele Konten, Keyring, zweiter DB-Schreiber, Token im Log, Primer React, Primer Brand, CSS-CDN, eigenes Farbsystem neben Primer.

## Umsetzungsstand

Gebaut und mit `go test ./...`, `pytest worker` sowie einem Lauf gegen den echten Daemon geprüft:

- Schritt 1: Daemon, SQLite-Schema, Geheimnisdatei, Token, Auth, Health, Port belegt.
- Schritt 2: Primer-UI, Login, Absender, Lebenslauf hochladen und strukturieren, DIN-Vorlagen, WeasyPrint-Worker, Vorschau aus demselben Druckpfad.
- Schritt 3: SMTP-Konten, Claim mit Message-Id vor dem Dialog, Tageslimit, Single-Flight, Fehler und `uncertain`, Recovery.
- Schritt 4: IMAP-DSN-Parser, Bounce-Status, manuelles Neuversenden mit neuer Dedup-Zeile.
- Schritt 5: Arbeitsagentur-Suche, Kanalwahl, Dedup, Sprachmodell, Entwurf mit zwei PDFs, Modi search/generate/full_auto.
- Schritt 6: Portal-Worker mit Camoufox-Sitzung (open/continue/contacts/close, eine Sitzung, `flock` je Profil), Login/Captcha-Erkennung, VNC-Start, noVNC-Seite, Websocket-Proxy. Enrich liest erst die Portal-API und öffnet ohne Bewerbungsadresse die Detailseite im Worker; `needs_human` setzt Stelle und Lauf auf `needs_human` und startet den Handover (nicht unter `--headless`). „Weiter“ ruft `/portal/continue`, liest bei `cleared` die Kontakte, schließt VNC und setzt den Lauf ohne zweite Suche fort. Ohne veröffentlichte Adresse bleibt die Stelle `needs_contact`.
- Schritt 7: MCP mit Streamable HTTP, Bearer, allen zwölf Werkzeugen aus §15 (`jobs_enrich` neu, auch als `POST /api/jobs/enrich`) und der verbindlichen Instruktion.
- Schritt 8: Speicher- und Lastanzeige, Export-ZIP mit `gesendet` aus `sent_at` (Europe/Berlin mit Versatz), Logrotation.
- Browser-Profile und Proxies: Formulare auf `/browser` mit Anlegen, Bearbeiten, Löschen (Dialog) und Feldfehlern; JSON-CRUD `/api/profiles`, `/api/proxies`, `/api/proxies/{id}/secret`, `POST /api/browser/reset` je Profil. Proxy-Passwort nur in `secrets.json`, nie in Antworten, Seiten oder Logs.
- Konten: Anlegen, Bearbeiten (Passwortfelder leer = unverändert), Testen und Löschen in der UI.
- UI-Login mit eigenem UI-Token und Server-Sitzungen, getrennt vom MCP-Bearer (ARCHITECTURE §3).
- Portale laufen über `internal/source`: `Provider` (Suche, Detail, Kontakt-Extraktion) und `Registry`. Implementiert: Arbeitsagentur und Arbeit im Mühlenkreis (§6.2, HTTP ohne Browser).
- Login-Portale (§6.3): optionales `LoginProvider`, `ErrLoginRequired`, Worker-Marker, `portal_sessions` (§4.14), `needs_login` für Stelle und Lauf mit Fortsetzen nach dem Login-Handover, Banner in jeder Seite, `/portals` mit „Anmelden“/„Prüfen“ (nur UI-Sitzung), `GET /api/portals/sessions`, MCP `queue_status.login_required`. Noch kein echtes Portal mit Login angebunden; getestet mit Fake-Provider und Fake-Worker.
- Suchprofile: Anlegen über Dashboard und `POST /api/search-profiles`; das Profil bestimmt das Portal des Laufs.

ARCHITECTURE §6.1 beschreibt jetzt die v6-Suche und das v4-Detail; `pc/v5/jobs` antwortet seit 2026 mit 403, der v5-Parser bleibt als Rückfall.

Offen und bewusst nicht vorgetäuscht:

- Camoufox ist in dieser Umgebung nicht installiert. Der Portal-Pfad ist mit Fakes und echten HTML-Ausschnitten getestet, aber nicht gegen einen echten Browser.
- Die Kontaktdaten der Arbeitsagentur liegen hinter einer Sicherheitsabfrage. Ohne Mensch im Handover bleibt eine Stelle ohne Adresse in der API `needs_contact`.
- Mühlenkreis ist standardmäßig an; Risiko (Nutzungsbedingungen, robots) ist in ARCHITECTURE §6.2 als von Juelz akzeptiert festgehalten.
- EURES-Kontaktweg für BA-Stellen (§6.4): eigene Komponente `internal/source/eures`, Schalter unter /portals, 10 s Abstand, 50 Anfragen am Tag, Backoff, Abbruch bei Sperre. Getestet mit anonymisierten Fixtures und Fake-Server; live nur die Struktur geprüft.
- `portals.enabled` wird durchgesetzt (§4.1): API, UI, MCP und Worker.
- Login-Handover gegen ein echtes Portal ist ungetestet (kein Camoufox, kein Portal mit Login angebunden).
