-- V019: caption style chosen in the guided journey (one of the journey caption style ids, for
-- example "karaoke" or "red-highlight"). An empty value keeps the original caption block /
-- word-by-word look selected by subtitle_style.

ALTER TABLE video_projects
    ADD COLUMN caption_style VARCHAR(64) NOT NULL DEFAULT '';
