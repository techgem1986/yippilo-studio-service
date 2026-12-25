-- Idempotent local-development seed. Never contains credentials or secrets.
INSERT INTO system_settings (setting_key, setting_value)
VALUES ('instance', '{"runtime":"local","seed":"phase-1"}'::jsonb)
ON CONFLICT (setting_key) DO NOTHING;
