-- V018: guided "Create a video" journey settings. A series keeps the creator's picks for the
-- background-music presets, caption style and visual effects so scheduled runs reproduce them,
-- and an automation configuration can target specific connected social accounts (in addition to
-- the platform-level destinations it already stores).

ALTER TABLE content_series
    ADD COLUMN background_music JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN caption_style    VARCHAR(64) NOT NULL DEFAULT '',
    ADD COLUMN visual_effects   JSONB NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE automation_configs
    ADD COLUMN social_account_ids JSONB NOT NULL DEFAULT '[]'::jsonb;
