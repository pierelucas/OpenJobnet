# SpamThatJob — Architektur

Stand: 2026-11-27. Dieses Dokument ist die verbindliche Spezifikation. Ein Bau darf Entscheidungen hier nicht erneut öffnen. Fehlt eine Angabe, gilt die näherliegende Auslegung dieses Textes, nicht der Code in `legacy/`.

`legacy/` ist der abgebrochene Prototyp. Er wird nicht importiert, nicht verlängert und nicht als Modulgrenze benutzt. Session-Cookies und Header aus `legacy/config.py` sind verboten.

## 1. Entscheidungen

| Thema | Entscheidung |
|---|---|
| Produkt | Lokaler Dienst. Sucht Stellen, erzeugt Bewerbungen, versendet Mail, bedient Portale mit menschlichem Handover. |
| Gateway | Go. Ein Binary `spamthatjob`. Einziger Schreiber der Datenbank. |
| Worker | Python. Camoufox für Portale, WeasyPrint für PDF. Kein Datenbankzugriff. |
| UI | Vom Gateway ausgeliefert. Go-Templates plus [Primer](https://primer.style/) Product UI als CSS. Keine SPA, kein Primer React, kein Tauri, kein Electron. |
| MCP | `github.com/modelcontextprotocol/go-sdk/mcp`, Streamable HTTP, klassischer `initialize`. |
| Speicher | SQLite, WAL, `modernc.org/sqlite`, ohne cgo. |
| Mail | SMTP des eigenen Postfachs. Mehrere Konten, ein Versand zur Zeit. IMAP für Bounces. |
| Nicht-Absender | Resend und Brevo sind ausgeschlossen. |
| Brief | Kanonisch HTML. Anhang ist PDF, erzeugt vor dem SMTP-Dialog. |
| Lebenslauf | Hochgeladene PDF unverändert, solange sie nicht bearbeitet wird. Bearbeiten ist eine gegliederte Fassung, dieselbe Druckstrecke. |
| Anhänge | Zwei Dateien. Nie eine verschmolzene PDF. |
| Browser | Ein Camoufox, ein Profil, eine Sperre. Handover nur in `/`. |
| Captcha | Wird nicht gelöst, nicht erkannt zum Zweck des Umgehens, nicht an den Agenten gegeben. |
| Dedup | Einstellbare Spanne, Voreinstellung 90 Tage. Überlebt Löschen. |
| Bind | Voreinstellung `127.0.0.1:47321`. |

Verworfen und nicht wieder einführen: Rust oder C++ als Produktsprache, TypeScript-Gateway, TypeScript-SPA, Primer React, Primer Brand, Laufzeit-CDN für CSS oder Icons, Playwright als Portal-Browser, `page.pdf()` über Camoufox, Typst, OS-Keyring als kanonischer Geheimnisspeicher, Fingerabdruck-Rotation, `python -m camoufox server` als Handover, paralleles Senden über mehrere Konten, geratene E-Mail-Adressen, OCR aus `legacy/ocr_testing/`.

## 2. Prozesse

Es gibt genau zwei langlebige Prozesse.

1. `spamthatjob daemon` besitzt SQLite, Queue, SMTP, IMAP, HTTP, MCP und die Control-UI. Nur dieser Prozess schreibt die Datenbank. CLI, UI und MCP sind Clients dieses Prozesses. Ein zweiter Schreiber ist ein Fehler.
2. Der Python-Worker wird vom Daemon gestartet und beendet. Er hält das Camoufox-Profil und druckt PDF. Er öffnet die Datenbank nicht.

Kein weiterer Dienst. Kein Prometheus, kein separates VNC-Produkt, kein zweites Binary für die UI.

### 2.1 Listener

Ein Listener. Voreinstellung `127.0.0.1:47321`. Port und Bind stehen in der Prozesskonfiguration, nicht in der Datenbank.

| Pfad | Rolle |
|---|---|
| `/` | Control-UI. Fällt unter `--headless` weg. |
| `/api/` | JSON-API. Bleibt unter `--headless`. |
| `/mcp` | MCP Streamable HTTP. Bleibt unter `--headless`. |
| `/handover/{id}/view` | noVNC-Seite, nur bei `needs_human`. |
| `/handover/{id}/ws` | Websocket-Proxy auf das lokale VNC. Nicht öffentlich gebunden. |

`--headless` bedeutet: `/` und die Handover-Seiten werden nicht ausgeliefert. API und MCP bleiben. Ein Handover ist dann unmöglich, betroffene Aufträge bleiben `needs_human`. Ein virtueller Bildschirm ohne erreichbare `/`-Ansicht ist kein Handover.

Ist der Port belegt, startet der Daemon nicht. Kein Ausweichen auf `0.0.0.0`.

Erreichbarkeit eines headless Servers ist ein SSH-Tunnel oder ein explizit gesetztes Bind mit demselben Login wie die UI. Ein offener Port ohne Authentifizierung ist verboten. Der VNC-Port wird nie veröffentlicht. Nur der Daemon spricht mit ihm, nur auf `127.0.0.1`.

### 2.2 Verzeichnisse

Laufzeitdaten liegen außerhalb des Repos.

| Pfad | Inhalt | Rechte |
|---|---|---|
| `~/.config/spamthatjob/config.toml` | Bind, Port, Datenpfad, Python-Interpreter | 0640 |
| `~/.local/share/spamthatjob/` | Datenwurzel, wenn `data_dir` leer ist | 0700 |
| `{data}/spamthatjob.db` | SQLite | 0600 |
| `{data}/secrets.json` | SMTP-, IMAP-, Proxy-, LLM-Geheimnisse | 0600 |
| `{data}/mcp.token` | Bearer für API und MCP | 0600 |
| `{data}/profiles/{id}/` | Camoufox-Profil | 0700 |
| `{data}/artifacts/{application_id}/` | PDFs | 0700 |
| `{data}/exports/` | Export-ZIPs | 0700 |
| `{data}/fonts/` | Kopie der mitgelieferten Schrift, vom Render gelesen | 0755 |
| `{data}/logs/` | Gateway- und Worker-Log, ohne Körper, ohne Geheimnisse, ohne Handover-Eingaben | 0700 |

`XDG_CONFIG_HOME` und `XDG_DATA_HOME` gelten, wenn gesetzt.

### 2.3 Zielbaum beim Bau

Diese Pfade existieren beim Schreiben dieses Dokuments nicht. Der Bau legt sie an. Nichts davon importiert `legacy/`.

```
cmd/spamthatjob/main.go
internal/daemon/
internal/store/
internal/mail/
internal/imap/
internal/queue/
internal/run/
internal/source/
internal/source/arbeitsagentur/
internal/document/
internal/handover/
internal/httpapi/
internal/mcp/
internal/ui/
internal/metrics/
internal/secret/
worker/spamthatjob_worker.py
worker/portal.py
worker/print.py
worker/requirements.txt
templates/letter/din5008-a.html
templates/letter/din5008-b.html
templates/letter/plain.html
templates/cv/default.html
templates/ui/
assets/fonts/LiberationSans-Regular.ttf
assets/fonts/LiberationSans-Bold.ttf
assets/fonts/LiberationSans-Italic.ttf
assets/fonts/LiberationSans-BoldItalic.ttf
assets/primer/primer.css
assets/primer/VERSION
assets/octicons/*.svg
prompts/cover-letter.md
config.example.toml
```

Go-Modulpfad: `github.com/pierelucas/SpamThatJob`.

Worker-Abhängigkeiten, gepinnt in `worker/requirements.txt`: `camoufox`, `playwright` in der von dieser Camoufox-Version verlangten Fassung, `weasyprint`. Kein `camoufox-js`. Der Daemon startet `{data}/worker-venv/bin/python` wenn vorhanden, sonst den in `config.toml` gesetzten Interpreter.

## 3. Authentifizierung

Zwei getrennte Geheimnisse. Der Bearer öffnet die UI nicht, der UI-Token ist kein Bearer.

- API und MCP: `Authorization: Bearer {token}`. Token entsteht beim ersten Start, 32 Byte, hex, Datei `mcp.token`, Modus 0600.
- UI: `POST /login` mit dem UI-Token aus `ui.token` (32 Byte, hex, 0600, nie gleich dem Bearer). Der Daemon legt eine zufällige Sitzungs-ID im Speicher an (12 h, höchstens 64 Sitzungen) und setzt sie als Cookie `stj_ui`, HttpOnly, SameSite=Strict, Secure unter TLS. Das Cookie trägt nie einen Token. Logout und Neustart beenden Sitzungen.
- Eine Anfrage gilt nur dann als `user`, wenn sie eine gültige Sitzung und keinen `Authorization`-Header trägt. Alles andere ist `agent`. Routen „nur UI“ (Versandfreigabe, Konten, Zugangsdaten, LLM-Schlüssel, Proxy-Passwort, Browser-Reset, Token drehen, Neuversenden) antworten `agent` mit 403.
- Drehen: „MCP-Token drehen“ ersetzt `mcp.token`, UI-Sitzungen bleiben. „UI-Token drehen“ ersetzt `ui.token` und beendet alle Sitzungen. Beide verlangen eine getippte Bestätigung.
- Migration: Fehlt `ui.token`, legt der Daemon ihn beim Start an und loggt nur den Pfad. Alte Cookies `stj_session` werden ignoriert; die Login-Seite nennt den Pfad und erklärt, wenn jemand den MCP-Token eingibt.

OpenCode spricht MCP nicht mit Cookie. Ausschnitt, den die UI kopierbar anzeigt. Das Token steht nicht in der OpenCode-Konfiguration, nur in der Umgebung `SPAMTHATJOB_MCP_TOKEN`.

```jsonc
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "servers": {
      "spamthatjob": {
        "type": "remote",
        "url": "http://127.0.0.1:47321/mcp",
        "oauth": false,
        "headers": {
          "Authorization": "Bearer {env:SPAMTHATJOB_MCP_TOKEN}"
        }
      }
    }
  }
}
```

`oauth: false` ist Pflicht. Handshake ist der klassische `initialize`, damit der Client mit Protokoll `legacy` verbindet. Servername `spamthatjob`. Werkzeuge heißen danach `spamthatjob_{tool}`.

Die Session-Id aus `_meta["ai.opencode/sessionID"]` wird an Schreibaufrufen gespeichert. Sie authentifiziert nicht.

## 4. Datenmodell

SQLite, WAL, `busy_timeout` 5000 ms, genau eine Verbindung mit Schreibrecht im Daemon. Fremdschlüssel an.

Zeitstempel sind UTC, RFC3339 in der API, `TEXT` in SQLite. Geldbeträge gibt es nicht.

### 4.1 `portals`

Keine freie Liste. Zeilen entstehen aus dem Code-Register beim Start, per Upsert auf `id`. Ein Portal ohne Adapter erscheint nicht.

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | TEXT | PK. Portale: `arbeitsagentur`, `muehlenkreis` |
| `name` | TEXT | NOT NULL |
| `can_search` | INTEGER | 0/1 |
| `can_email` | INTEGER | 0/1 |
| `needs_login` | INTEGER | 0/1: Provider implementiert `LoginProvider` (§6.3). Ein Captcha ist kein Login. |
| `enabled` | INTEGER | 0/1. Neue Portale aus dem Register kommen mit 1 (an); der Nutzer schaltet unter /portals (nur UI-Sitzung). Ein Neustart schaltet nicht zurück. |

Ausgeschaltet heißt (`app.ErrPortalDisabled`, API 409 `portal_disabled`): kein Laufstart (API, UI, MCP `search_run`), kein Fortsetzen (API, UI, MCP `queue_resume`), keine Anreicherung, kein Login-Handover und kein `PortalOpen` an den Browser-Worker. Der Runner pausiert einen laufenden Lauf mit Grund `portal_disabled`; das Ausschalten selbst pausiert den aktiven Lauf des Portals und beendet dessen Browser-Sitzung. Jeder Wechsel schreibt ein Ereignis `portal` (`entity_id` = rowid, `reason` = Portal-ID). **Bereits eingereihte Bewerbungen (`queued`) werden weiter gesendet, auch wenn ihr Portal ausgeschaltet wird; sie hängen am Mailkonto, nicht am Portal (Entscheidung Juelz, 29.11.2026).** Wer das nicht will, bricht sie unter Bewerbungen ab.

### 4.2 `search_profiles`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `portal_id` | TEXT | FK `portals.id` |
| `name` | TEXT | NOT NULL |
| `query_json` | TEXT | JSON, portal-spezifisch |
| `created_at` | TEXT | NOT NULL |
| `updated_at` | TEXT | NOT NULL |

Arbeitsagentur-`query_json`: `was`, `wo`, `umkreis_km`, `size`, `max_pages`. Keine fest verdrahtete Seite 2. `page` ist Laufzustand, kein Profil.

### 4.3 `jobs`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `portal_id` | TEXT | FK |
| `external_id` | TEXT | NOT NULL |
| `title` | TEXT | |
| `company` | TEXT | |
| `location` | TEXT | |
| `url` | TEXT | |
| `external_url` | TEXT | ATS-Link, wenn die Quelle einen liefert |
| `raw_json` | TEXT | unveränderte Quelle |
| `status` | TEXT | siehe §5.1 |
| `channel` | TEXT | `email` oder `portal` oder NULL |
| `score` | REAL | NULL erlaubt |
| `created_at` | TEXT | |
| `updated_at` | TEXT | |

`UNIQUE(portal_id, external_id)`.

### 4.4 `contacts`

Extrahierte Tatsache. Keine geratene Adresse. Kein `vorname.nachname@firma`.

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `job_id` | INTEGER | FK `jobs.id` ON DELETE CASCADE |
| `kind` | TEXT | `email`, `phone`, `person` |
| `value` | TEXT | NOT NULL |
| `source` | TEXT | `api`, `page` oder `eures` (§6.4) |

Mehrere Zeilen pro Stelle erlaubt. Die Bewerbungsadresse ist die `email`-Zeile, die der Enricher als Bewerbungskontakt markiert: zusätzliche Spalte `is_application` INTEGER NOT NULL DEFAULT 0. Höchstens eine `is_application=1` pro Stelle. Durchsetzen in der Transaktion, nicht nur in der UI.

### 4.5 `applications`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `job_id` | INTEGER | FK |
| `attempt` | INTEGER | NOT NULL, beginnt bei 1 |
| `channel` | TEXT | `email` oder `portal` |
| `status` | TEXT | siehe §5.2 |
| `to_email` | TEXT | bei `email` NOT NULL ab `queued` |
| `smtp_account_id` | INTEGER | FK, NULL bis zum Einreihen |
| `subject` | TEXT | |
| `body_html` | TEXT | kanonischer Brief, ohne Layout-Gerüst |
| `body_text` | TEXT | Textalternative |
| `template_id` | TEXT | |
| `rule_id` | INTEGER | FK |
| `sample_id` | INTEGER | FK, NULL erlaubt |
| `cv_id` | INTEGER | FK |
| `message_id` | TEXT | vor dem SMTP-Dialog gesetzt |
| `provider` | TEXT | `smtp` |
| `provider_message_id` | TEXT | Antwort des Servers, wenn vorhanden |
| `error` | TEXT | |
| `agent_session_id` | TEXT | |
| `manual_resend` | INTEGER | 0/1 |
| `queued_at` | TEXT | |
| `claimed_at` | TEXT | |
| `sent_at` | TEXT | |
| `created_at` | TEXT | |
| `updated_at` | TEXT | |

`UNIQUE(job_id, attempt)`.

### 4.6 `artifacts`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `application_id` | INTEGER | FK ON DELETE CASCADE |
| `kind` | TEXT | `anschreiben_pdf`, `lebenslauf_pdf` |
| `path` | TEXT | absolut unter `{data}/artifacts` |
| `bytes` | INTEGER | NOT NULL |
| `sha256` | TEXT | NOT NULL |

Ein Auftrag mit Status ab `drafted` hat beide Kinds. Fehlt eine, ist der Status nicht `drafted`.

### 4.7 `runs`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `portal_id` | TEXT | FK |
| `search_profile_id` | INTEGER | FK |
| `mode` | TEXT | `search`, `generate`, `full_auto` |
| `status` | TEXT | `running`, `paused`, `needs_human`, `stopped` |
| `smtp_account_id` | INTEGER | FK, NULL außer bei `full_auto` |
| `browser_profile_id` | INTEGER | FK, NULL wenn der Lauf keinen Browser braucht |
| `started_at` | TEXT | |
| `stopped_at` | TEXT | |

Höchstens ein Lauf mit Status ungleich `stopped`. Durchsetzen beim Insert.

### 4.8 `dedup`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `key_kind` | TEXT | `portal_ref` oder `recipient` |
| `key_value` | TEXT | NOT NULL |
| `applied_at` | TEXT | NOT NULL |
| `application_id` | INTEGER | FK, NULL wenn der Auftrag gelöscht wurde |

Index `(key_kind, key_value, applied_at)`. Kein ewiges UNIQUE. Die Sperre ist eine Abfrage: Treffer mit `applied_at > now - span`.

`portal_ref` = `portal_id + "\n" + external_id`. `recipient` = kleingeschriebene Bewerbungsadresse.

### 4.9 `smtp_accounts`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `label` | TEXT | |
| `host` | TEXT | |
| `port` | INTEGER | |
| `username` | TEXT | |
| `from_address` | TEXT | |
| `mailbox_type` | TEXT | siehe §7.2 |
| `daily_cap` | INTEGER | NOT NULL, mindestens 1 |
| `min_interval_seconds` | INTEGER | NOT NULL, mindestens 20, Voreinstellung 45 |
| `imap_host` | TEXT | NULL erlaubt, dann keine Bounce-Sicht |
| `imap_port` | INTEGER | |
| `imap_username` | TEXT | NULL heißt: SMTP-Benutzer |

Passwörter stehen nicht in dieser Tabelle.

### 4.10 `browser_profiles`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `name` | TEXT | |
| `locale` | TEXT | NOT NULL, Voreinstellung `de-DE` |
| `timezone` | TEXT | NOT NULL, Voreinstellung `Europe/Berlin` |
| `proxy_id` | INTEGER | FK, NULL erlaubt |
| `humanize` | INTEGER | 0/1, Voreinstellung 1 |
| `dir` | TEXT | `{data}/profiles/{id}` |

Verboten als Spalten und als JSON: WebGL-Override, Fingerabdruck-Rotation, GeoIP-Drehung, COOP-Abschaltung, Captcha-Koordinaten. Ein Profil, das einen Proxy hat, behält Locale und Zeitzone. Sie werden nicht pro Auftrag geändert. Der Nutzer setzt sie passend zum Proxy-Ausgang. Die Software rotiert sie nicht.

### 4.11 `proxies`

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `name` | TEXT | |
| `server` | TEXT | `scheme://host:port` |
| `username` | TEXT | NULL erlaubt |

Passwort nur in `secrets.json` unter `proxies.{id}`. Ein Proxy gehört zu Profilen. Ein Auftrag wählt ein Profil, keinen Proxy. Rotation pro Request ist verboten.

### 4.12 Dokumenttabellen

`sender_identity` — genau eine Zeile.

| Spalte | |
|---|---|
| `name`, `street`, `zip`, `city`, `phone`, `email`, `place` | TEXT, alle NOT NULL außer `phone` |

`cv_documents`

| Spalte | Typ |
|---|---|
| `id` | INTEGER PK |
| `name` | TEXT |
| `original_path` | TEXT, NULL wenn nie hochgeladen |
| `original_sha256` | TEXT |
| `structured_json` | TEXT, NULL solange nicht bearbeitet |
| `attachment_source` | TEXT, `original` oder `rendered` |
| `updated_at` | TEXT |

`letter_templates` — Upsert aus dem Code. Nutzer lädt kein CSS hoch.

| `id` | Bedeutung |
|---|---|
| `din5008-a` | DIN 5008:2020 Form A |
| `din5008-b` | DIN 5008:2020 Form B |
| `plain` | dieselben Felder, schlichtes Gerüst |

`letter_rules`

| Spalte | |
|---|---|
| `id`, `name`, `language`, `max_chars`, `salutation`, `required_sections_json`, `forbid_invented_facts` | `forbid_invented_facts` ist immer 1. Die UI bietet kein Ausschalten. |

`letter_samples`

| Spalte | |
|---|---|
| `id`, `name`, `body_text`, `created_at` | Text, kein Layout |

`settings` — Schlüssel/Wert.

| Schlüssel | Voreinstellung |
|---|---|
| `dedup_days` | `90` |
| `prefer_email` | `1` |
| `agent_may_send` | `0` |
| `active_template_id` | `din5008-a` |
| `active_rule_id` | ID der mitgelieferten Standardregel |
| `active_cv_id` | NULL, blockiert Erzeugen |
| `llm_base_url` | NULL |
| `llm_model` | NULL |

### 4.13 `events`

Append-only. Jeder Statuswechsel eine Zeile: `id`, `at`, `entity` (`job`, `application`, `run`, `portal_session`, `portal`), `entity_id`, `from_status`, `to_status`, `reason`, `actor` (`user`, `agent`, `daemon`), `agent_session_id`. Kein Update, kein Delete außer beim Löschen der zugehörigen Bewerbung. Dedup-Zeilen bleiben auch dann.

### 4.14 `portal_sessions`

Anmeldezustand je Portal und Browser-Profil. Keine Zugangsdaten: die Sitzung selbst sind Cookies und Storage im Profilverzeichnis `{data}/profiles/{id}` (persistenter Browser-Kontext).

| Spalte | Typ | Constraint |
|---|---|---|
| `id` | INTEGER | PK |
| `portal_id` | TEXT | FK `portals` |
| `browser_profile_id` | INTEGER | FK `browser_profiles`, ON DELETE CASCADE |
| `state` | TEXT | `unknown`, `logged_in`, `expired` |
| `reason` | TEXT | Klasse: `http`, `dom`, `search`, `handover`, `check`, `check_login`, `profile_reset`, … nie Seiteninhalt |
| `checked_at` | TEXT | letzte Prüfung |
| `changed_at` | TEXT | letzter Zustandswechsel |

UNIQUE (`portal_id`, `browser_profile_id`). Ohne Zeile gilt `unknown`. Ein Wechsel schreibt ein Ereignis `portal_session`; eine Prüfung ohne Wechsel nur `checked_at`. Bestehende Datenbanken bekommen die Tabelle beim Öffnen (`CREATE TABLE IF NOT EXISTS`). Browserdaten löschen (§9.4) setzt die Sitzungen des Profils auf `unknown`.

## 5. Zustände

### 5.1 Stelle `jobs.status`

```
found → enriched → ready
found → needs_human → enriched
found|needs_contact → needs_login → found   # Anmeldung abgelaufen, nach Login weiter
enriched → needs_contact
ready → blocked          # Dedup-Treffer
* → skipped              # Nutzer
```

`ready` heißt: Kanal steht fest und der Kanal ist bedienbar. `email` braucht `is_application=1`. `portal` braucht `external_url` oder die Portal-Detailseite und ein Browser-Profil am Lauf.

Kanalwahl: gibt es eine Bewerbungsadresse und `prefer_email=1`, ist der Kanal `email`. Sonst, wenn nur ein Portal-Link da ist, `portal`. Sonst `needs_contact`. Kein dritter Weg.

### 5.2 Bewerbung `applications.status`

```
drafting → drafted → queued → sending → sent
sending → failed              # SMTP lehnt vor Accept ab
sending → uncertain           # Prozess weg nach Claim, oder Abbruch nach Claim
sent → bounced                # IMAP-DSN
drafting → failed             # Erzeugen oder Druck fehlgeschlagen
queued → cancelled
drafted → cancelled
```

`drafted` ist nur legal, wenn beide Artifact-Zeilen existieren und die Dateien lesbar sind. Der Übergang ist eine Transaktion, die die Zeilen mitschreibt.

### 5.3 Lauf `runs.status`

```
running ↔ paused
running → needs_human → running
running → needs_login → running              # Anmeldung abgelaufen; Login-Handover setzt fort
running → paused                             # auch: Portal ausgeschaltet (portal_disabled)
running|paused|needs_human|needs_login → stopped
```

Neustart des Daemons: jeder Lauf, der nicht `stopped` ist, wird `paused`. Nichts läuft von selbst weiter. `sending` wird `uncertain` und zählt gegen das Tageslimit. Kein erneuter SMTP-Versuch.

### 5.4 Steuerung

| Aktion | Wirkung |
|---|---|
| Pausieren | Laufende SMTP- oder Browser-Aktion endet. Nichts Neues beginnt. Lauf `paused`. |
| Fortfahren | Lauf `running`, nächster legaler Schritt. |
| Stoppen | Lauf `stopped`. `queued` desselben Laufs wird `drafted`. Nichts wird weiter angefasst. |
| Abbrechen | Eine Stelle oder eine Bewerbung. Lauf läuft weiter. `queued` wird `cancelled`. Nach Claim ist Abbruch `uncertain`, kein zweiter Versuch. |

Full Auto, das auf `needs_human` trifft, setzt den Lauf auf `needs_human` und sendet nicht an dieser Stelle vorbei. Eine abgelaufene Anmeldung ist kein Fehler: Stelle und Lauf gehen auf `needs_login`, die Sitzung auf `expired`. Nach erfolgreichem Login gehen die Stellen des Portals auf `found`, wartende Läufe desselben Portals und Profils auf `running`; eine fertige Suche wird nicht wiederholt.

## 6. Quellen

```go
type Source interface {
    ID() string
    Search(ctx context.Context, q Query, page int) (listings []Listing, done bool, err error)
    Enrich(ctx context.Context, job Job) (Detail, error)
}
```

`Enrich` darf `ErrNeedsHuman` zurückgeben. Es darf keine Adresse konstruieren.

### 6.1 Arbeitsagentur

Einziger mitgelieferter Adapter. ID `arbeitsagentur`.

Implementiert als `Provider` (`internal/source`): `Source` plus `Info`, `ParseQuery`, `DetailPage` und `ContactsFromPage`, registriert in der `Registry` des Daemons. Die Kontaktregeln (`internal/source/contacts.go`) gelten für jeden Provider gleich.

Verneinung des Mailwegs (`internal/source/mailintent.go`, eine Stelle für alle Quellen): `ApplicationByMail` liest aus einem Bewerbungshinweis `ja`, `nein`, `unklar` oder `keine Aussage`. Nein ist „E-Mail“ mit einer Verneinung im selben Satz („keine Bewerbung per E-Mail“, „nicht per Mail“, „Bewerbungen per E-Mail werden nicht berücksichtigt“, „no applications by email“, „please do not email“) oder „nur/ausschließlich“ mit einem anderen Weg („ausschließlich postalisch“, „nur über das Portal“). Eine Verneinung in einem anderen Satz oder über einen anderen Kanal („…, nicht per Post“, „sondern per E-Mail“) kippt ein eindeutiges Ja nicht; „Fragen per E-Mail an …“ ist keine Aussage. Ja und Nein im selben Text sind `unklar`. Wirkung (`ClassifyContext`, `GateContacts`): Nein → keine Adresse wird Bewerbungsadresse, auch nicht `bewerbung@`; sie bleiben Kontakte für Rückfragen. Unklar → keine Kontakte aus diesem Text (im Zweifel kein Kontakt). Das gilt für den Kontext einer Adresse und für den ganzen Text (Beschreibung, Bewerbungsverfahren, Bewerbungshinweise). Der Hinweis im gespeicherten Detail-JSON (`ApplicationHinter`, BA: `stellenangebotsBeschreibung`) gilt auch für Kontakte aus dem EURES- und dem Browserweg derselben Stelle.

Suche: `GET https://rest.arbeitsagentur.de/jobboerse/jobsuche-service/pc/v6/jobs` mit `angebotsart=1`, `pav=false`, Profilfelder `was`, `wo`, `umkreis`, `size` (Voreinstellung 25), sowie `page` aus dem Lauf, höchstens `max_pages` Seiten (Voreinstellung 3). Öffentlicher Client-Header `X-API-Key: jobboerse-jobsuche` ist erlaubt. Cookies aus `legacy/` sind verboten. Zwischen zwei Anfragen liegen mindestens 1,5 s. Antwortfeld `ergebnisliste`, Gesamtzahl `maxErgebnisse`. Mapping: `referenznummer` → `external_id`, `stellenangebotsTitel` → `title`, `firma` → `company`, Ort aus `stellenlokationen[0].adresse` (`plz`, `ort`), `externeURL` → `external_url`. `pc/v5/jobs` antwortet seit 2026 mit 403; der Parser liest das alte Schema (`stellenangebote`, `refnr`, `titel`, `arbeitgeber`, `arbeitsort.ort`, `externeUrl`) nur noch als Rückfall. Der Tippfehler `argbeitsort` aus `legacy/` wird nicht übernommen.

Anreicherung, Stufe 1: `GET https://rest.arbeitsagentur.de/jobboerse/jobsuche-service/pc/v4/jobdetails/{base64(refnr)}` (Standard-Base64, URL-escaped; andere Versionen dieses Pfads antworten 403). Das Detail hat kein Kontaktfeld; Adressen stehen höchstens im Freitext `stellenangebotsBeschreibung` und zählen nur mit Bewerbungskontext (Quelle `api`). Das JSON wird in `jobs.detail_json` gespeichert, `externeURL` ergänzt eine leere `external_url`.

Anreicherung, Stufe 1b: Liefert Stufe 1 keine Bewerbungsadresse, fragt die App den EURES-Kontaktweg (§6.4) mit der Referenznummer.

Anreicherung, Stufe 2: Liefert auch Stufe 1b keine Bewerbungsadresse und hat der Lauf ein Browser-Profil, öffnet der Worker `https://www.arbeitsagentur.de/jobsuche/jobdetail/{refnr}`, lehnt den Cookie-Hinweis ab (`button[data-testid="bahf-cookie-disclaimer-btn-ablehnen"]`) und liest den Block `#jobdetails-kontaktdaten-block` unter „Informationen zur Bewerbung“ (Quelle `page`). Die Arbeitsagentur zeigt die Kontaktdaten erst nach einer Sicherheitsabfrage (`#captchaForm`); das ist `needs_human` mit Grund `captcha` und startet den Handover. Eine Adresse zählt nur, wenn sie als Bewerbungskontakt steht. Sonst `needs_contact` oder, mit `external_url`, `portal`.

Captcha ist `ErrNeedsHuman`, kein OCR. Die Arbeitsagentur braucht keinen Login (`needs_login=0`); sie implementiert `LoginProvider` nicht.

### 6.2 Arbeit im Mühlenkreis

ID `muehlenkreis`, JobZENTRALE des Jobcenters Minden-Lübbecke (Technik Jobnet.AG). Kein Login. Standardmäßig an (Entscheidung Juelz, 29.11.2026). Analyse: Review-Ordner `runde3/PORTAL-ANALYSE.md`.

**Risiko, von Juelz am 29.11.2026 bewusst akzeptiert:**
- Nutzungsbedingungen (`/api/v1/jobnews/settings?sid=mi`, Feld `jc_notes`, „Rechtliche Hinweise“): „Jede Form des Weiterverkaufs oder der technischen Weiternutzung in Datenbanksystemen des hier angebotenen Services oder der angebotenen Inhalte ist untersagt.“ SpamThatJob speichert Stellen in SQLite.
- robots: Der Mühlenkreis-Host hat keine robots.txt. `https://job-server.net/robots.txt` (dieselbe Jobnet-Technik) sperrt `/jobnet/ang/showangex.php` und `/jobnet/jobview`; der Provider ruft `showangex.php` auf dem Mühlenkreis-Host ab.
- Gegenmaßnahmen: Mindestabstand 2 s, höchstens 5 Seiten × 50 Treffer je Lauf, kein Jobnet-Proxy, Portal unter /portals abschaltbar.

Suche: `GET https://www.arbeit-im-muehlenkreis.de/api/v1/jobnews/form_job_list` mit `sid=mi`, `jobnews_type=1`, `location_id` (aus `wo` über `api/v1/jobnews/location_query`, sonst `location_id` im Profil, sonst Kreis `1206NW31`), `radius`, `fulltext=1` und `q` (aus `was`), `mode=AND`, `qmode=2`, `page`, `per_page` (Voreinstellung 25, höchstens 50; höchstens 5 Seiten). Antwort `jobs` als Zeilen `[datum, id, titel, ort, firma, …]`, Gesamtzahl `amt`. Mindestabstand 2 s je Anfrage.

Anreicherung: `GET /jobnet/ang/showangex.php?sid=mi&idang={id}` ist ein Rahmen; das iframe `sh_top` bestimmt die Art.
- `page=top` (eigenes Inserat): HTML mit festen IDs. Adressen aus `#contact-email` im Arbeitgeber-Block zählen als Bewerbungsadresse nur, wenn `#job-content-text3` (Bewerbungsverfahren) eine Bewerbung per E-Mail nennt und nicht verneint (§6.1, Verneinung); sonst Kontakt ohne Bewerbungsflag. Verneint der Anzeigentext den Mailweg, hat keine Adresse ein Bewerbungsflag; widersprüchlich: kein Kontakt. Der Block „Das Stellenangebot betreut“ und die Fußzeile (Jobcenter) werden verworfen. Adressen im Anzeigentext nach den gemeinsamen Regeln.
- `jobshortview` (Fremdquelle, z. B. Indeed): nur der Original-Link → `external_url`, Kanal `portal`.
- `europa.eu/eures` (Stelle der BA über EURES): BA-Referenznummer in `detail_json`, EURES-ID und Referenz an die App. Kontakte holt der EURES-Kontaktweg (§6.4) direkt bei europa.eu, nie der Jobnet-Proxy `job-server.net/jobnet/jobview` aus dem Rahmen.
Kein Browserweg (`DetailPage` leer).

### 6.3 Login-Portale

Optional: `LoginProvider { Login() LoginSpec }` mit `URL` (Login-Seite), `CheckURL`, `LoginURLPrefixes`, `LoginSelectors`, `LoggedInSelector`, `ConsentRejectSelector`. Die Registry lehnt `NeedsLogin` ohne `LoginSpec` ab.

- Erkennung: HTTP-Provider geben `ErrLoginRequired` bei 401/403 oder Redirect auf ein Login-Präfix (`source.LoginExpiredHTTP`). Der Worker meldet `needs_human` mit Grund `login`, wenn ein Login-Präfix, ein Login-Marker oder ein Passwortfeld greift oder der Angemeldet-Marker fehlt; bei einem Login-Provider ist das `needs_login`, kein Captcha-Handover.
- Login: nur aus der UI-Sitzung (`POST /portals/{id}/login`, `uiOnly`). Der Worker öffnet `URL` im Browser-Profil, der Daemon startet VNC (`/handover/0`, Grund `login`). Der Mensch meldet sich selbst an; der Worker füllt und klickt nichts. „Anmeldung fertig“ ruft `continue`: angemeldet → Sitzung `logged_in`, Browser zu, Fortsetzen (§5.4). Sonst bleibt der Handover offen. „Prüfen“ öffnet `CheckURL` ohne Handover.
- Gespeichert wird nur der Zustand (§4.14). Zugangsdaten, Cookies und Seiteninhalt gehen nie in Datenbank, Log, API oder MCP.

### 6.4 EURES-Kontaktweg für BA-Stellen

Eigene Komponente `internal/source/eures`, in der App zwischen Stufe 1 (JSON) und Stufe 2 (Browser) aller BA-Stellen: Arbeitsagentur (`Detail.BARefnr`) und Mühlenkreis-EURES-Stellen (`Detail.EURESID`). Entscheidung Juelz 29.11.2026; Risiken in AUDIT.md (R3b-2).

- Quelle: `GET https://europa.eu/eures/api/jv-searchengine/public/jv/id/{id}?requestLang=de`, direkt und ohne Proxy. `{id}` ist die EURES-ID aus dem Link oder Base64 (ohne Padding) von „{refnr} 1“. `https://europa.eu/robots.txt` sperrt `/eures` nicht und setzt `Crawl-delay: 10`.
- Wirkung: EURES liefert die Ansprechperson (`jvProfiles.{lang}.personContacts[].communications.emails[].uri`), die die BA auf ihrer Detailseite erst nach einer Sicherheitsabfrage zeigt. Der Weg umgeht damit die Sicherheitsabfrage der BA; er löst kein Captcha.
- Schalter: Einstellung `eures_contacts` (`0` aus, sonst an; Voreinstellung an). Nur die UI-Sitzung schaltet (`POST /portals/eures`, `PUT /api/eures`); lesen dürfen Bearer und MCP (`GET /api/eures`, `queue_status.eures`).
- Grenzen:
  - Mindestens 10 s zwischen zwei Anfragen, auch wenn weniger konfiguriert ist.
  - Höchstens 50 Anfragen je Kalendertag. Der Zähler `eures_requests` liegt in `settings` und übersteht einen Neustart; gezählt wird jeder Versuch.
  - Backoff bei 429, 5xx und 401 (EURES meldet sein Rate-Limit als 401): 1, 2, 4 … höchstens 60 min; ein größeres `Retry-After` hat Vorrang (Deckel 24 h). Keine Wiederholung derselben Anfrage.
  - Abbruch bei 403, HTML statt JSON oder einem Captcha-Hinweis: Der Weg bleibt bis zum Neustart gesperrt und wird nicht umgangen.
  - Ehrlicher User-Agent `SpamThatJob/0.1 (…)`. Keine Cookies, keine Tokens, kein Referer, kein Proxy.
- Kontaktregel (unverändert, §6.1): Die Adresse einer Ansprechperson ist nur dann Bewerbungsadresse, wenn `applicationInstructions` eine Bewerbung per E-Mail nennt und nicht verneint (§6.1, Verneinung). Sonst ist sie Kontakt ohne Bewerbungsflag. Verneinen Hinweise, Beschreibung oder die BA-Stellenbeschreibung den Mailweg, hat keine EURES-Adresse ein Bewerbungsflag; widersprüchlich: kein Kontakt. Adressen in Hinweisen und Beschreibung zählen nach den gemeinsamen Regeln. Höchstens eine Bewerbungsadresse.
- Daten: Gespeichert werden nur E-Mail-Kontakte (`contacts.source = eures`). Kein EURES-JSON, keine Namen, keine Telefonnummern. Im Log stehen nur Fehlerklassen (`eures_blocked`, `eures_daily_limit` …).
- Fehler, Grenze, Sperre oder ausgeschaltet: Die Anreicherung läuft weiter mit Stufe 2 oder `needs_contact`.

## 7. Mail

### 7.1 Schnittstelle

```go
type MailSender interface {
    Send(ctx context.Context, msg Outbound) (providerMessageID string, err error)
}
```

`Outbound` trägt `From`, `To`, `Subject`, `Text`, `HTML`, `MessageID`, `Attachments`. Die Queue kennt den Anbieter nicht. Die Pflichtimplementierung ist `SmtpSender`. Eine spätere `SesSender`-Implementierung derselben Signatur ist erlaubt und nicht Teil des ersten baufähigen Schnitts. Sie darf die Queue nicht ändern.

Resend und Brevo werden nicht implementiert und nicht als Konfigurationsoption angeboten.

### 7.2 Konten und Limit

Mehrere Zeilen in `smtp_accounts`. Ein Prozess, ein SMTP-Dialog zur Zeit, global, nicht pro Konto. Konten werden nicht parallel benutzt.

Wählt der Nutzer einen Postfachtyp, füllt die UI `daily_cap` mit dem Vorschlag und zeigt den Text. Eine von Hand geänderte Zahl bleibt, bis der Typ erneut gewählt wird.

| `mailbox_type` | Vorschlag | Text |
|---|---|---|
| `gmail` | 30 | Hartes Limit liegt bei etwa 500. Viele verschiedene Empfänger mit Anhang sperren früher. |
| `google_workspace` | 50 | Hartes Limit liegt bei etwa 2000. Dieselbe Warnung. |
| `gmx` | 15 | Sperren deutlich früher als bei Gmail. |
| `mailbox_org` | 30 | Privatpostfach, kein Massenkanal. |
| `own_domain` | 30 | Nur sinnvoll mit SPF, DKIM und DMARC. Höher erst nach Tagen ohne Bounces. |

Der Zähler eines Kontos ist die Zahl der Bewerbungen dieses Kontos mit Status `sent` oder `uncertain`, deren `claimed_at` auf den laufenden lokalen Tag fällt. Ist der Zähler >= `daily_cap`, wird nicht geclaimt. Der Lauf bleibt `running` und prüft nach Mitternacht weiter, sofern er nicht pausiert wurde. Die Mitternacht ist die lokale Zeitzone des Hosts.

Abstand: nach einem Dialog wartet der Sender `min_interval_seconds` plus gleichverteilte 0–15 Sekunden. Unter 20 Sekunden lehnt die API ab.

### 7.3 Claim

```
BEGIN IMMEDIATE
UPDATE applications
   SET status='sending', message_id=?, claimed_at=?, updated_at=?
 WHERE id=? AND status='queued'
-- message_id = "<uuid>@<domain-aus-from>"
-- rows_affected muss 1 sein, sonst ROLLBACK und nicht senden
COMMIT
-- erst jetzt SMTP
UPDATE applications
   SET status='sent', provider_message_id=?, sent_at=?, updated_at=?
 WHERE id=? AND status='sending' AND message_id=?
```

SMTP-Ablehnung vor Accept: `failed`, Fehlertext gespeichert, kein Dedup-Eintrag. Accept und anschließender Prozessverlust: beim Start `uncertain`, Dedup-Eintrag wird geschrieben, weil die Mail den Server erreicht haben kann. Dedup für `sent` und `uncertain`.

`To` ist genau die `is_application`-Adresse. Kein Cc an geratene Adressen. Anhänge sind die beiden Artifact-Dateien, Dateiname `Anschreiben.pdf` und `Lebenslauf.pdf`. Körper der Mail ist ein kurzer Hinweis auf die Anhänge, nicht der Brief. Fehlt eine Datei zur Claim-Zeit, wird nicht geclaimt, Status zurück auf `drafted` ist verboten; Status wird `failed`.

### 7.4 IMAP und Neuversand

Jedes Konto kann IMAP tragen. Der Poller läuft im Daemon, Intervall 5 Minuten, nur INBOX, nur ungelesene Nachrichten vom Typ DSN (`multipart/report`, `message/delivery-status`). Zuordnung über die gespeicherte `message_id`. Treffer setzt `sent` → `bounced` und speichert den Diagnose-Code in `error`. Der Poller ist kein Mail-Client. Er lädt keine Anhänge herunter und zeigt keine fremden Mails.

Ohne IMAP bleibt eine spätere Unzustellbarkeit unsichtbar. Die UI sagt das am Konto. Sofortige SMTP-Fehler sind davon unabhängig sichtbar.

Neu versenden legt `attempt+1` an, kopiert Brief und Layout-Bezug, druckt neu, setzt `manual_resend=1`, reiht ein. Das ist die einzige Umgehung der Dedup-Sperre. Full Auto und MCP dürfen `manual_resend` nicht setzen. Der neue Versuch schreibt neue Dedup-Zeilen und verschiebt das Fenster.

## 8. Dokumente

Inhalt und Layout sind getrennt. Ein Formwechsel druckt neu und ruft das Sprachmodell nicht auf.

### 8.1 Lebenslauf

Hochladen akzeptiert `application/pdf` bis 10 MB. `attachment_source=original`. Die Datei wird bytegenau angehängt.

Bearbeiten öffnet `structured_json`:

```json
{
  "name": "",
  "contact": {"email": "", "phone": "", "city": ""},
  "profile": "",
  "experience": [{"title": "", "org": "", "from": "", "to": "", "points": []}],
  "education": [{"title": "", "org": "", "from": "", "to": ""}],
  "skills": []
}
```

Speichern setzt `attachment_source=rendered` und druckt `templates/cv/default.html` über WeasyPrint. Zurück auf `original` ist eine eigene Aktion und nur legal, wenn `original_path` existiert. Ein PDF-Editor im Browser existiert nicht.

### 8.2 Anschreiben

Das Modell liefert JSON, nichts sonst:

```json
{"salutation": "", "paragraphs": [""], "closing": ""}
```

Der Server prüft: JSON, `paragraphs` nicht leer, Länge <= `max_chars`, keine HTML-Tags in den Feldern. Unzulässig heißt `failed`, kein Anhang, kein Versand.

Das Gerüst kommt aus `templates/letter/{template_id}.html`. Platzhalter sind die Absenderzeile, Empfänger, Ort, Datum, Betreff, Anrede, Absätze, Gruß, Name. Das Modell füllt Betreff, Anrede, Absätze, Gruß. Betreff ist `Bewerbung als {title}`. Datum ist der lokale Tag des Drucks, Format `2. Januar 2006` auf Deutsch.

DIN-Geometrie steht nur in den Template-Dateien. Go kennt keine Millimeter. Form A und Form B folgen DIN 5008:2020. Akzeptanz ist ein Sichtvergleich des Drucks mit der Norm, kein hartcodiertes Maß in Go.

Eigene Muster sind `letter_samples.body_text`. Sie gehen als Stilvorgabe in den Prompt, nicht als HTML und nicht als Text, der wörtlich übernommen werden soll. Die UI nimmt kein Nutzer-CSS und kein Nutzer-HTML als Design an.

### 8.3 Regeln

Die mitgelieferte Regel `standard`:

- Sprache `de`
- `max_chars` 2500
- Anrede aus der Kontaktperson, sonst `Sehr geehrte Damen und Herren`
- Pflichtabschnitte: Bezug, Eignung, Schluss
- erfundene Stationen verboten

Der Prompt in `prompts/cover-letter.md` erhält nur: Regel, strukturierten Lebenslauf oder den Hinweis, dass nur die hochgeladene Datei existiert und keine Stationen erfunden werden dürfen, Muster als Stil, Stellentitel, Firma, Ort, Auszug der Ausschreibung. Er erhält keine SMTP-Zugänge und keine Browser-Cookies.

### 8.4 Druck

`worker/print.py` startet Camoufox nicht. WeasyPrint, A4, Schrift ausschließlich über `@font-face` aus `{data}/fonts`. Die vier Liberation-Sans-Schnitte werden beim Start aus `assets/fonts/` dorthin kopiert. Ein Template, das eine Netzwerk-URL, `script` oder `iframe` enthält, lässt den Druck fehlschlagen.

Der Druck läuft beim Übergang nach `drafted`, nicht im SMTP-Dialog. Vorschau in der UI ist dieser Druck, als PDF ausgeliefert, nicht eine zweite Bildschirm-CSS.

Absenderzeile unvollständig: Erzeugen wird abgelehnt, HTTP 409, Grund `sender_incomplete`. Kein aktiver Lebenslauf: HTTP 409, Grund `cv_missing`.

### 8.5 Sprachmodell

OpenAI-kompatibel, `POST {llm_base_url}/chat/completions`. Schlüssel in `secrets.json` unter `llm.api_key`. Timeout 60 Sekunden, ein Versuch, kein stilles Wiederholen. Modellname aus `settings.llm_model`.

## 9. Browser und Handover

### 9.1 Worker-Protokoll

Der Daemon startet den Worker mit Umgebungsvariable `STJ_WORKER_TOKEN` und `STJ_WORKER_ADDR=127.0.0.1:0`. Der Worker schreibt die echte URL einmal nach stdout als Zeile `READY url`. Danach ist stdout Log. Der Daemon ist der einzige Client. Header `Authorization: Bearer`.

| Methode | Pfad | Wirkung |
|---|---|---|
| `POST` | `/portal/open` | Profil, URL, locale, timezone, proxy, humanize. Startet Camoufox, wenn keins läuft. |
| `GET` | `/portal/status` | `idle`, `working`, `needs_human`, `closed`. Grund bei `needs_human`: `login` oder `captcha` oder `unknown`. |
| `POST` | `/portal/continue` | Liest die Seite neu. Antwort `cleared` oder `still_blocked`. |
| `POST` | `/render` | HTML-Pfad hinein, PDF-Pfad heraus. Startet keinen Browser. |

Der Worker lehnt einen zweiten `/portal/open` ab, solange eine Sitzung läuft. Profilsperre: `flock` auf `{profile}/.lock`, gehalten solange Camoufox läuft. Ein zweiter Worker auf dasselbe Profil ist verboten. Der Daemon startet nur einen Worker.

Camoufox-Aufruf: Python `camoufox.async_api.AsyncCamoufox`, `persistent_context=True`, `user_data_dir` aus der Profilzeile, `locale` und `timezone` aus der Profilzeile, `humanize` aus der Profilzeile, Proxy nur wenn `proxy_id` gesetzt ist. Display immer virtuell (`headless="virtual"`), auch lokal. Es gibt keinen zweiten Weg über ein nach vorn geholtes Fenster. `python -m camoufox server` wird nicht verwendet.

Der Worker exportiert keine Cookies, keinen Storage und kein Screenshot an den Daemon, außer die Statuszeile. Logs ohne Seiteninhalt.

### 9.2 Wann `needs_human`

Der Portal-Adapter erklärt Schritte, die er selbst tun darf: Seite öffnen, Cookie-Hinweis der Arbeitsagentur bestätigen, Text lesen, Bewerbungsadresse entnehmen, eine bereits bekannte Datei in ein klar beschriftetes Dateifeld legen. Alles andere, insbesondere Passwortfeld, zweiter Faktor und Captcha, ist sofort `needs_human`. Kein Rateversuch, kein OCR, kein Klick auf Verdacht in ein Captcha.

### 9.3 Ansicht in `/`

Bei `needs_human` startet der Daemon auf dem virtuellen Display ein an `127.0.0.1` gebundenes VNC, ephemeral Port, nur solange der Zustand hält. Die UI-Seite `/handover/{job_id}` bettet noVNC ein. Das Websocket läuft über `/handover/{job_id}/ws` und wird nur an eine gültige UI-Sitzung vermittelt, deren Nutzer den Handover geöffnet hat. MCP bekommt diese Vermittlung nicht.

Tastatureingaben und Mausereignisse werden nicht geloggt. Die Ansicht zeigt die Seite, sie ist kein Formular im Daemon.

„Weiter“ ruft `POST /portal/continue`. `cleared` setzt den Auftrag fort und schließt VNC. `still_blocked` lässt die Ansicht offen. Andere Portal-Aufträge warten auf die Sperre. Der E-Mail-Kanal wartet nicht.

### 9.4 Browserdaten löschen

Aktion in der UI, Bestätigung durch Eingabe von `PROFIL LOESCHEN`. Der Daemon beendet den Worker, löst die Sperre, löscht `{data}/profiles/{id}/`. Bewerbungen, PDFs, SMTP-Zugänge und Dedup bleiben. Danach ist die nächste Portal-Nutzung ein Login.

## 10. Läufe und Modi

Ein Lauf bindet ein Portal, ein Suchprofil, einen Modus und bei Bedarf ein Browser-Profil. Full Auto bindet zusätzlich ein SMTP-Konto.

| Modus | Suche | Erzeugen | Senden |
|---|---|---|---|
| `search` | ja | nein | nein |
| `generate` | ja | ja | nein |
| `full_auto` | ja | ja | ja |

Erzeugen und Einreihen sind zusätzlich Aktionen auf vorhandenen Stellen, unabhängig vom Modus. Sie gelten für die Auswahl in der Liste.

Full Auto sendet nur `email`-Stellen, die `drafted` sind, deren Dedup frei ist und deren Konto Limit hat. `portal`-Stellen gehen bis `needs_human` und nicht darüber hinaus ohne „Weiter“. Ein Agent kann `mode` nicht auf `full_auto` setzen. Die UI kann es.

Suche blättert `page` von 1 bis `max_pages` oder bis `done`. Jede neue `external_id` wird eingefügt. Bekannte IDs werden nicht überschrieben, außer `raw_json` und `updated_at`.

## 11. Dedup

Spanne `settings.dedup_days`, Voreinstellung 90, Minimum 1, Maximum 3650.

Vor dem Erzeugen eines Versandauftrags und noch einmal in der Claim-Transaktion: Sperre, wenn eine Zeile mit demselben `portal_ref` oder derselben Empfängeradresse jünger als die Spanne ist. Treffer setzt die Stelle auf `blocked` und erzeugt keine Bewerbung. Full Auto überspringt `blocked`.

Löschen einer Bewerbung löscht ihre Artifacts und ihre `events`, nicht ihre `dedup`-Zeilen. `application_id` wird dort NULL.

Die manuelle Neusendung ist die einzige Aktion, die trotz Sperre einen Versuch anlegt. Sie schreibt danach neue Dedup-Zeilen.

## 12. Control-UI

Eine Oberfläche, serverseitig gerendert, progressive Verbesserung nur dort, wo ein Template nicht reicht: noVNC-Insel, Auslastung per `fetch` alle 2 Sekunden, Formularbestätigungen. Kein zweites Frontend-Projekt.

### 12.1 Primer

Die Control-UI folgt [Primer Product UI](https://primer.style/product/). Brief- und Lebenslauf-PDFs bleiben DIN-Templates. Primer gilt dort nicht.

Eingebunden wird die CSS-Fassung, nicht die React-Bibliothek. `@primer/css` ist im Wartungsmodus. Das ist akzeptiert, weil der Daemon keine SPA ist. Klassen und Markup stammen aus der vendorten Fassung `@primer/css@22.3.3` (`dist/primer.css`). Tokens kommen aus dieser Datei, nicht aus nachgebauten Hex-Werten. Icons sind SVG aus `@primer/octicons@19.43.0`, nur die benutzten Dateien. Beides liegt im Binary (`embed`). Kein `<link>` auf unpkg, jsDelivr oder primer.style zur Laufzeit. Kein `package.json` im Produktbaum, kein Node-Build des Daemons.

`<html lang="de" data-color-mode="light" data-light-theme="light" data-dark-theme="dark">`. Ein Schalter im Kopf setzt `data-color-mode` und das Cookie `stj_color_mode` auf `light` oder `dark`. Voreinstellung `light`. Kein eigenes Farbsystem.

Jede Seite nutzt das Primer-Seitenraster: Kopf mit Produktname, `UnderlineNav` für die Wege aus der Tabelle unten, eine `Pagehead`-Zeile, eine primäre `btn-primary`. Zerstören ist `btn-danger` in einem nativen `<dialog>` mit Primer-Overlay-Klassen, nicht `window.confirm`. Leere Listen sind `blankslate`. Fehler sind `flash flash-error`. `needs_human` ist `flash flash-warn` und verdrängt die primäre Aktion. Tabellen sind Primer-Tabellen. Formulare sind `form-group` plus `form-control`. Das Tageslimit ist eine Primer-`Progress`. Moduswahl ist eine `BtnGroup` aus Radios. Status ist ein `State` oder `Label`, nicht eine eigene Farbklasse.

| Status | Darstellung |
|---|---|
| `ready`, `sent`, `running` | `State--open` |
| `queued`, `drafting`, `paused`, `found` | `Label--attention` |
| `failed`, `bounced`, `cancelled` | `State--closed` |
| `needs_human`, `uncertain` | `flash-warn` plus `State` |
| `blocked`, `skipped`, `needs_contact` | `Label` neutral |

Keine Utility-Klasse aus dem Kopf erfinden, wenn Primer eine hat. Eigene CSS-Datei nur für die noVNC-Fläche (`height`, `min-height`). Keine Schrift, kein Radius, kein Grau daneben. Fokusringe von Primer bleiben. Die Oberfläche bleibt deutsch. Primer liefert das Aussehen, nicht die Begriffe.

Jede Ansicht hat eine primäre Aktion. Zerstören verlangt eine Bestätigung. Der Laufstatus ist auf jeder Seite sichtbar. Ein `needs_human` verdrängt die primäre Aktion durch den Link zum Handover. Fehlertexte kommen aus `error`, nicht aus einer zweiten Quelle.

| Pfad | Inhalt |
|---|---|
| `/` | Lauf: Portal, Suchprofil, Modus, Konto, Profil. Start, Pause, Fortfahren, Stoppen. |
| `/jobs` | Treffer, Filter nach Status, Auswahl, Erzeugen, Einreihen, Abbrechen. |
| `/applications` | Eine Liste, Filter `drafted`, `sent`, `failed`, `bounced`, `uncertain`. Export, Löschen, Neu versenden. |
| `/applications/{id}` | Brief-PDF, Lebenslauf-PDF, Ereignisse, Fehler. |
| `/handover/{job_id}` | Live-Ansicht und „Weiter“. |
| `/portals` | Register. Nur vorhandene Adapter. Fähigkeiten und ob Anmeldung nötig ist. |
| `/documents/cv` | Hochladen, bearbeiten, Quelle des Anhangs. |
| `/documents/letters` | Klickbare Karten der drei Templates, aktive Wahl, PDF-Vorschau. |
| `/documents/samples` | Muster anlegen, Text, löschen. |
| `/documents/rules` | Regeln, ohne Schalter für erfundene Stationen. |
| `/browser` | Profile, Locale, Zeitzone, Proxy, humanize, Daten löschen. |
| `/accounts` | SMTP und IMAP, Postfachtyp, Limit, Testverbindung. |
| `/system` | Platte nach Kategorie, CPU, Speicher, Last von Host, Daemon und Worker. |
| `/settings` | Dedup-Spanne, `prefer_email`, Absender, LLM, Token drehen, Agent-Senden. |

Testverbindung eines SMTP-Kontos öffnet und schließt die Verbindung, sendet keine Mail. IMAP analog.

Export: Auswahl wird zu `{data}/exports/{utc-stempel}.zip` mit `applications.csv` und den beiden PDFs je Bewerbung. Die UI lädt die ZIP. Export zählt in der Plattenanzeige. Löschen eines Exports löscht die ZIP, nicht die Bewerbung.

## 13. HTTP-API

JSON, UTF-8. Fehlerkörper: `{"error":"code","message":"..."}`. Authentifizierung wie §3. Schreibende Aufrufe, die aus MCP kommen, setzen `actor=agent` und speichern die Session-Id.

| Methode | Pfad | Wirkung |
|---|---|---|
| `GET` | `/api/health` | `ok`, Version, ob Worker lebt |
| `GET` | `/api/portals` | Register |
| `GET` | `/api/portals/sessions` | Anmeldezustand je Portal und Profil, wartende Stellen und Läufe |
| `POST` | `/api/portals/{id}/login` | nur UI-Sitzung: Login-Handover starten (`browser_profile_id`) |
| `POST` | `/api/portals/{id}/sessions/{profile}/check` | nur UI-Sitzung: Anmeldung prüfen |
| `GET`, `POST` | `/api/search-profiles` | Suchprofile; `query` wird vom Provider geprüft |
| `PUT` | `/api/portals/{id}` | nur UI-Sitzung: `{"enabled": bool}` (§4.1) |
| `GET` | `/api/eures` | Zustand des EURES-Kontaktwegs (§6.4) |
| `PUT` | `/api/eures` | nur UI-Sitzung: `{"enabled": bool}` |
| `GET` | `/api/jobs` | Filter `status`, `q`, `portal_id` |
| `GET` | `/api/jobs/{id}` | Stelle, Kontakte, letzte Bewerbung |
| `POST` | `/api/runs` | Start. Körper: `portal_id`, `search_profile_id`, `mode`, optional `smtp_account_id`, `browser_profile_id` |
| `POST` | `/api/runs/{id}/pause` | |
| `POST` | `/api/runs/{id}/resume` | |
| `POST` | `/api/runs/{id}/stop` | |
| `POST` | `/api/jobs/{id}/cancel` | |
| `POST` | `/api/jobs/{id}/generate` | Entwurf für die Auswahl-ID. Auswahl-Batch ist `POST /api/jobs/generate` mit `{"ids":[]}` |
| `POST` | `/api/jobs/enqueue` | `{"ids":[], "smtp_account_id":n}` |
| `GET` | `/api/applications` | Filter `status` |
| `GET` | `/api/applications/{id}` | |
| `POST` | `/api/applications/{id}/resend` | nur UI-Sitzung, nicht MCP |
| `DELETE` | `/api/applications/{id}` | Query `release_dedup` existiert nicht. Dedup bleibt. |
| `POST` | `/api/applications/export` | `{"ids":[]}` → `{"path":..., "url":"/exports/{name}"}` |
| `GET` | `/api/handover` | aktiver Handover oder `null` |
| `POST` | `/api/handover/{job_id}/continue` | |
| `GET` | `/api/metrics` | siehe §14 |
| `GET` | `/api/storage` | Bytes je Kategorie |
| `GET` | `/api/settings` | ohne Geheimnisse |
| `PUT` | `/api/settings/dedup` | `{"days":n}` |
| `PUT` | `/api/settings/sender` | Absenderzeile |
| `PUT` | `/api/settings/llm` | URL und Modell, kein Schlüssel |
| `PUT` | `/api/settings/llm-key` | Schlüssel, Antwort ohne Echo |
| `POST` | `/api/settings/token/rotate` | |
| `PUT` | `/api/settings/agent-send` | `{"enabled":bool}` |
| `CRUD` | `/api/accounts` | ohne Passwort in GET |
| `PUT` | `/api/accounts/{id}/secret` | |
| `CRUD` | `/api/proxies` | ohne Passwort in GET |
| `CRUD` | `/api/profiles` | |
| `CRUD` | `/api/samples` | |
| `CRUD` | `/api/rules` | |
| `POST` | `/api/cv` | Upload multipart |
| `PUT` | `/api/cv/{id}` | structured_json |
| `POST` | `/api/browser/reset` | Körper `{"profile_id":n,"confirm":"PROFIL LOESCHEN"}` |

`POST /api/runs` mit `mode=full_auto` aus einem MCP-Aufruf antwortet 403 `agent_cannot_arm_send`, auch wenn `agent_may_send=1`. Der Agent startet den Versand nur über `worker_start` auf bereits `queued` Aufträgen, und nur wenn `agent_may_send=1`.

## 14. Platte und Auslastung

`GET /api/storage` läuft höchstens alle 30 Sekunden neu und cached. Kategorien: `db`, `profiles`, `artifacts`, `exports`, `other`. Summe ist die Datenwurzel, nicht die ganze Platte.

`GET /api/metrics` jede Sekunde neu berechnet, UI pollt alle 2 Sekunden.

```json
{
  "host": {"cpu_percent": 0, "mem_used_bytes": 0, "mem_total_bytes": 0, "disk_used_bytes": 0, "disk_total_bytes": 0},
  "gateway": {"rss_bytes": 0},
  "worker": {"rss_bytes": 0, "running": false}
}
```

Linux: `/proc/stat`, `/proc/meminfo`, `statfs` der Datenwurzel, `/proc/{pid}/status`. Kein zusätzlicher Agent, kein Export nach außen.

## 15. MCP

Werkzeuge sind dünne Hüllen über denselben Funktionen wie die HTTP-Handler. Geschäftslogik im MCP-Adapter ist ein Fehler. Initialize-Anweisung, wörtlich:

```
Du bedienst SpamThatJob. Bewirb nur Stellen mit veröffentlichter Bewerbungsadresse oder über den Portal-Handover. Rate keine Adressen. Hebe kein Tageslimit an. Lies keine Zugangsdaten. Löse kein Captcha. Wenn der Status needs_human ist, nenne dem Nutzer den Pfad /handover/{id} und warte. Wenn der Status needs_login ist oder queue_status login_required meldet, bitte den Nutzer, sich unter /portals selbst anzumelden, und warte; melde dich nie selbst an und frage nie nach Zugangsdaten. Meldet ein Werkzeug portal_disabled, ist das Portal unter /portals ausgeschaltet; nur der Nutzer schaltet es ein. Full Auto kannst du nicht starten.
```

| Werkzeug | Wirkung |
|---|---|
| `jobs_list` | Filter wie `GET /api/jobs` |
| `job_get` | eine Stelle |
| `search_run` | startet Lauf mit Modus `search` oder `generate`, nie `full_auto` |
| `jobs_enrich` | fehlende Details für IDs |
| `drafts_generate` | wie `POST /api/jobs/generate` |
| `queue_add` | einreihen, Dedup und Limit gelten |
| `queue_remove` | `queued` → `drafted` |
| `queue_status` | Restlimit, Pause, Zähler, Handover-Pfad |
| `queue_pause` | |
| `queue_resume` | |
| `worker_start` | nur wenn `agent_may_send=1`, nur bereits `queued` |
| `settings_get` | ohne Geheimnisse, inklusive Limit und Rest |

Nicht vorhanden und nicht nachrüsten ohne Änderung dieses Dokuments: Rohmail, Limit setzen, SMTP setzen, Passwort lesen, Cookie lesen, Screenshot, Captcha-Bild, `mode=full_auto`, Dedup löschen, Browserdaten löschen.

Resources: `job://{id}`, `application://{id}`. Inhalt ist das API-Objekt ohne `raw_json` über 32 KB; größeres `raw_json` wird abgeschnitten und als gekürzt markiert.

`worker_start` bei ausgeschalteter Policy: Tool-Fehler, kein stilles Ignorieren.

## 16. Konfiguration

`config.toml`, Prozess, Neustart nötig:

```toml
bind = "127.0.0.1"
port = 47321
data_dir = ""
worker_python = ""
```

Leeres `data_dir` heißt `~/.local/share/spamthatjob`. Leeres `worker_python` heißt `{data}/worker-venv/bin/python`.

Alles, was ein Lauf ändern können muss, liegt in SQLite: Suchprofile, Dedup-Spanne, aktive Vorlage, Regeln, Konten, Profile.

`secrets.json`:

```json
{
  "smtp": {"1": {"password": "", "imap_password": ""}},
  "proxies": {"1": {"password": ""}},
  "llm": {"api_key": ""}
}
```

Schlüssel sind die Integer-IDs als String. Die Datei wird vor dem Lesen auf Modus 0600 geprüft. Abweichender Modus: Daemon startet nicht.

## 17. Logs

Stdout und `{data}/logs/gateway.log`, Rotation bei 10 MB, drei Dateien. Worker analog `worker.log`. Verboten im Log: Passwörter, Bearer, Cookie, Mail-Körper, Brieftext, Handover-Tasten, Cookies des Profils, vollständige Ausschreibungstexte. Erlaubt: IDs, Statuswechsel, SMTP-Statuscode, Fehlerklasse.

## 18. Abhängigkeitsreihenfolge

Kein Release-Schnitt. Dies ist die Reihenfolge, in der der Bau auf dem eigenen Ergebnis aufsitzt. Jeder Schritt ist Teil derselben Spezifikation.

1. Modul, Daemon, SQLite-Migrationen, Geheimnisdatei, Health.
2. UI-Login, Settings, Absender, Lebenslauf, Templates, Regeln, Muster, Druck.
3. SMTP-Konten, Claim, Versand, Limit, Pause, Stopp, Abbruch, `uncertain`.
4. IMAP-Poller, Bounce-Sicht, manuelle Neusendung.
5. Arbeitsagentur-Suche, Dedup, Modi `search` und `generate`.
6. Worker, Profil, virtueller Display, Handover, Portal-Anreicherung.
7. MCP über dieselben Funktionen.
8. Platte, Auslastung, Export, Browserdaten löschen.

Ein Schritt gilt als fertig, wenn die zugehörigen Akzeptanzkriterien in §19 für ihn grün sind. Spätere Schritte dürfen frühere Invarianten nicht lockern.

## 19. Akzeptanzkriterien

- `legacy/` wird von Go und vom Worker nicht importiert. Ein Test sucht das Modulverzeichnis nach dem String `legacy/config` und nach dem Cookie-Namen `wwwarbeitsagentur` und schlägt fehl, wenn er ihn findet.
- Zweiter Datenbankschreiber existiert nicht. CLI ohne laufenden Daemon spricht HTTP und öffnet die Datei nicht.
- Port belegt: Prozess endet mit Fehlercode ungleich 0.
- `--headless`: `GET /` ist 404, `GET /api/health` ist 200, `POST /mcp` nimmt den Handshake an.
- Zwei PDF-Anhänge an einer gesendeten Mail, Namen `Anschreiben.pdf` und `Lebenslauf.pdf`. Körper ist nicht der Brief.
- WeasyPrint-Pfad startet keinen Camoufox-Prozess. Ein Test prüft die Prozessliste während `/render`.
- `page.pdf` kommt im Worker nicht vor.
- Claim schreibt `message_id`, bevor der SMTP-Dial beginnt. Ein abgebrochener Prozess danach lässt `uncertain` und sendet nicht erneut.
- Zweites Senden derselben `portal_ref` innerhalb von 90 Tagen unterbleibt, auch nach Löschen der Bewerbung.
- `POST /api/applications/{id}/resend` mit MCP-Bearer antwortet 403.
- `POST /api/runs` mit `mode=full_auto` und MCP-Bearer antwortet 403.
- `worker_start` bei `agent_may_send=0` ist ein Tool-Fehler.
- Handover-Websocket ohne UI-Cookie wird abgelehnt. VNC lauscht nur auf `127.0.0.1` und ist nach `cleared` zu.
- MCP-`job_get` enthält kein Screenshot und kein Cookie.
- Profil-Reset löscht nur das Profilverzeichnis.
- Tageslimit zählt `sent` und `uncertain`. Der 31. Versand eines Kontos mit Limit 30 findet nicht statt.
- Zwei Konten senden nicht überlappend. Ein Test hält den ersten Dialog offen und erwartet, dass der zweite nicht beginnt.
- Vorschau-PDF und Anhang haben dasselbe SHA256.
- Formwechsel von `din5008-a` nach `din5008-b` erzeugt keinen LLM-Aufruf.
- Unvollständiger Absender: Erzeugen antwortet 409.
- Geheimnisdatei mit Modus 0644: Daemon startet nicht.
- Log-Datei einer erfolgreichen Bewerbung enthält nicht den Brieftext und nicht das SMTP-Passwort.
- Portalliste enthält `arbeitsagentur` und kein Portal ohne Adapter.
- UI bietet keine Felder für WebGL, Fingerabdruck oder Captcha-Parameter.
- Jede Control-UI-Seite lädt `/assets/primer.css` aus dem Binary, nicht von einem CDN. Das HTML hat `data-color-mode`. Tabellen, primäre Aktion und Fehler nutzen die Klassen aus §12.1.
- Templates enthalten weder `@primer/react` noch `unpkg.com` noch `jsdelivr`. Brief-PDFs enthalten keine Primer-Klassen.

## 20. Legacy

`legacy/` bleibt als Historie im Repo. Sie ist nicht lauffähig zu machen, nicht zu reparieren und nicht zu referenzieren. Bekannte Brüche, die der neue Code nicht wiederholen darf: `argbeitsort`, Session-Cookies, `SessionLocal` als Instanz benutzt, Camoufox-Test ohne Anbindung, leeres `parser/htmlToPDF.py`, OCR-Captcha-Versuch.
