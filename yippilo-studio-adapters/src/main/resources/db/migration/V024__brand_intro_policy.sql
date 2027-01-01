-- V024: story-first opening policy for branded videos (P1.2, REQ-VQ-07).
--
-- A branded render used to open with a two-second welcome frame (logo + brand name) ahead of the
-- first story beat. New series now open story-first: the first scene is visible from the first
-- frame, the brand name stays as the top-right watermark and the "Like & Follow" end card stays.
-- The welcome frame is still available per series (brand_intro_enabled = TRUE).
--
-- Existing rows default to TRUE so every series and video project created before this migration
-- keeps rendering exactly as it did; the application writes FALSE for newly created series, and a
-- video project copies its series' policy when it is built.

ALTER TABLE content_series
    ADD COLUMN IF NOT EXISTS brand_intro_enabled BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE video_projects
    ADD COLUMN IF NOT EXISTS brand_intro_enabled BOOLEAN NOT NULL DEFAULT TRUE;
