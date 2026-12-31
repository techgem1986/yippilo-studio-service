-- V023: the journey art-style prompt hints carry the "clearly lit subject, readable on a small
-- screen" wording (up to 131 characters), which no longer fits the 120-character visual_style
-- column the journey copies the hint into. Widen the column to the new series limit.

ALTER TABLE content_series
    ALTER COLUMN visual_style TYPE VARCHAR(200);
