package store

const seedSQL = `
INSERT INTO portals (id, name, can_search, can_email, needs_login, enabled)
VALUES ('arbeitsagentur', 'Arbeitsagentur', 1, 1, 1, 1)
ON CONFLICT(id) DO NOTHING;

INSERT INTO letter_templates (id, name) VALUES
    ('din5008-a', 'DIN 5008 Form A'),
    ('din5008-b', 'DIN 5008 Form B'),
    ('plain', 'Schlicht')
ON CONFLICT(id) DO NOTHING;

INSERT INTO letter_rules (name, language, max_chars, salutation, required_sections_json, forbid_invented_facts)
SELECT 'standard', 'de', 2500, '', '["Bezug","Eignung","Schluss"]', 1
WHERE NOT EXISTS (SELECT 1 FROM letter_rules);

INSERT INTO sender_identity (id, name, street, zip, city, phone, email, place)
VALUES (1, '', '', '', '', NULL, '', '')
ON CONFLICT(id) DO NOTHING;

INSERT INTO settings (key, value) VALUES
    ('dedup_days', '90'),
    ('prefer_email', '1'),
    ('agent_may_send', '0'),
    ('active_template_id', 'din5008-a')
ON CONFLICT(key) DO NOTHING;

INSERT INTO settings (key, value)
SELECT 'active_rule_id', CAST(id AS TEXT) FROM letter_rules ORDER BY id LIMIT 1
ON CONFLICT(key) DO NOTHING;

INSERT INTO search_profiles (portal_id, name, query_json, created_at, updated_at)
SELECT 'arbeitsagentur', 'Standard IT Minden',
       '{"was":"it","wo":"minden","umkreis_km":25,"size":25,"max_pages":3}',
       strftime('%Y-%m-%dT%H:%M:%SZ','now'), strftime('%Y-%m-%dT%H:%M:%SZ','now')
WHERE NOT EXISTS (SELECT 1 FROM search_profiles);
`
