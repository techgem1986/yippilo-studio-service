-- V021: publish quality gate report stored on every render attempt (FR-VID-015).
-- The report is produced by RenderQualityCheck and read by the video library / publishing gate.

ALTER TABLE video_renders
    ADD COLUMN IF NOT EXISTS quality_report JSONB NOT NULL DEFAULT '{}'::jsonb;
