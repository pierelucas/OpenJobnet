PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS portals (
    id          TEXT PRIMARY KEY,
    name        TEXT NOT NULL,
    can_search  INTEGER NOT NULL DEFAULT 0,
    can_email   INTEGER NOT NULL DEFAULT 0,
    needs_login INTEGER NOT NULL DEFAULT 0,
    enabled     INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE IF NOT EXISTS search_profiles (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    portal_id  TEXT NOT NULL REFERENCES portals(id),
    name       TEXT NOT NULL,
    query_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS jobs (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    portal_id    TEXT NOT NULL REFERENCES portals(id),
    external_id  TEXT NOT NULL,
    title        TEXT,
    company      TEXT,
    location     TEXT,
    url          TEXT,
    external_url TEXT,
    raw_json     TEXT,
    status       TEXT NOT NULL DEFAULT 'found',
    channel      TEXT,
    score        REAL,
    created_at   TEXT NOT NULL,
    updated_at   TEXT NOT NULL,
    UNIQUE (portal_id, external_id)
);

CREATE TABLE IF NOT EXISTS contacts (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id         INTEGER NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    kind           TEXT NOT NULL,
    value          TEXT NOT NULL,
    source         TEXT NOT NULL DEFAULT 'api',
    is_application INTEGER NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS contacts_one_application
    ON contacts(job_id) WHERE is_application = 1;

CREATE TABLE IF NOT EXISTS smtp_accounts (
    id                   INTEGER PRIMARY KEY AUTOINCREMENT,
    label                TEXT NOT NULL,
    host                 TEXT NOT NULL,
    port                 INTEGER NOT NULL,
    username             TEXT NOT NULL,
    from_address         TEXT NOT NULL,
    mailbox_type         TEXT NOT NULL,
    daily_cap            INTEGER NOT NULL CHECK (daily_cap >= 1),
    min_interval_seconds INTEGER NOT NULL DEFAULT 45 CHECK (min_interval_seconds >= 20),
    imap_host            TEXT,
    imap_port            INTEGER,
    imap_username        TEXT
);

CREATE TABLE IF NOT EXISTS proxies (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    name     TEXT NOT NULL,
    server   TEXT NOT NULL,
    username TEXT
);

CREATE TABLE IF NOT EXISTS browser_profiles (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    name      TEXT NOT NULL,
    locale    TEXT NOT NULL DEFAULT 'de-DE',
    timezone  TEXT NOT NULL DEFAULT 'Europe/Berlin',
    proxy_id  INTEGER REFERENCES proxies(id),
    humanize  INTEGER NOT NULL DEFAULT 1,
    dir       TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS cv_documents (
    id                INTEGER PRIMARY KEY AUTOINCREMENT,
    name              TEXT NOT NULL,
    original_path     TEXT,
    original_sha256   TEXT,
    structured_json   TEXT,
    attachment_source TEXT NOT NULL DEFAULT 'original',
    updated_at        TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS letter_templates (
    id   TEXT PRIMARY KEY,
    name TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS letter_rules (
    id                     INTEGER PRIMARY KEY AUTOINCREMENT,
    name                   TEXT NOT NULL,
    language               TEXT NOT NULL,
    max_chars              INTEGER NOT NULL,
    salutation             TEXT NOT NULL DEFAULT '',
    required_sections_json TEXT NOT NULL,
    forbid_invented_facts  INTEGER NOT NULL DEFAULT 1 CHECK (forbid_invented_facts = 1)
);

CREATE TABLE IF NOT EXISTS letter_samples (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    name       TEXT NOT NULL,
    body_text  TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sender_identity (
    id    INTEGER PRIMARY KEY CHECK (id = 1),
    name  TEXT NOT NULL,
    street TEXT NOT NULL,
    zip   TEXT NOT NULL,
    city  TEXT NOT NULL,
    phone TEXT,
    email TEXT NOT NULL,
    place TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS applications (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id              INTEGER NOT NULL REFERENCES jobs(id),
    attempt             INTEGER NOT NULL DEFAULT 1,
    channel             TEXT NOT NULL,
    status              TEXT NOT NULL,
    to_email            TEXT,
    smtp_account_id     INTEGER REFERENCES smtp_accounts(id),
    subject             TEXT,
    body_html           TEXT,
    body_text           TEXT,
    template_id         TEXT,
    rule_id             INTEGER REFERENCES letter_rules(id),
    sample_id           INTEGER REFERENCES letter_samples(id),
    cv_id               INTEGER REFERENCES cv_documents(id),
    message_id          TEXT,
    provider            TEXT,
    provider_message_id TEXT,
    error               TEXT,
    agent_session_id    TEXT,
    manual_resend       INTEGER NOT NULL DEFAULT 0,
    queued_at           TEXT,
    claimed_at          TEXT,
    sent_at             TEXT,
    created_at          TEXT NOT NULL,
    updated_at          TEXT NOT NULL,
    UNIQUE (job_id, attempt)
);

CREATE TABLE IF NOT EXISTS artifacts (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    application_id INTEGER NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
    kind           TEXT NOT NULL,
    path           TEXT NOT NULL,
    bytes          INTEGER NOT NULL,
    sha256         TEXT NOT NULL,
    UNIQUE (application_id, kind)
);

CREATE TABLE IF NOT EXISTS runs (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    portal_id          TEXT NOT NULL REFERENCES portals(id),
    search_profile_id  INTEGER NOT NULL REFERENCES search_profiles(id),
    mode               TEXT NOT NULL,
    status             TEXT NOT NULL,
    smtp_account_id    INTEGER REFERENCES smtp_accounts(id),
    browser_profile_id INTEGER REFERENCES browser_profiles(id),
    started_at         TEXT NOT NULL,
    stopped_at         TEXT
);

CREATE UNIQUE INDEX IF NOT EXISTS runs_one_active
    ON runs((1)) WHERE status <> 'stopped';

CREATE TABLE IF NOT EXISTS dedup (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    key_kind       TEXT NOT NULL,
    key_value      TEXT NOT NULL,
    applied_at     TEXT NOT NULL,
    application_id INTEGER REFERENCES applications(id) ON DELETE SET NULL
);

CREATE INDEX IF NOT EXISTS dedup_lookup ON dedup(key_kind, key_value, applied_at);

CREATE TABLE IF NOT EXISTS settings (
    key   TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS events (
    id               INTEGER PRIMARY KEY AUTOINCREMENT,
    at               TEXT NOT NULL,
    entity           TEXT NOT NULL,
    entity_id        INTEGER NOT NULL,
    from_status      TEXT,
    to_status        TEXT NOT NULL,
    reason           TEXT,
    actor            TEXT NOT NULL,
    agent_session_id TEXT
);

CREATE INDEX IF NOT EXISTS events_entity ON events(entity, entity_id, id);

-- Anmeldezustand je Portal und Browser-Profil. Keine Zugangsdaten: die
-- Sitzung selbst liegt als Cookies/Storage im Profilverzeichnis.
CREATE TABLE IF NOT EXISTS portal_sessions (
    id                 INTEGER PRIMARY KEY AUTOINCREMENT,
    portal_id          TEXT NOT NULL REFERENCES portals(id),
    browser_profile_id INTEGER NOT NULL REFERENCES browser_profiles(id) ON DELETE CASCADE,
    state              TEXT NOT NULL DEFAULT 'unknown' CHECK (state IN ('unknown', 'logged_in', 'expired')),
    reason             TEXT,
    checked_at         TEXT,
    changed_at         TEXT,
    UNIQUE (portal_id, browser_profile_id)
);
