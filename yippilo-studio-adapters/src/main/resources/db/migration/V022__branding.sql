-- V022: optional branding chosen in the last step of the guided journey. A series keeps the brand
-- the creator enabled (brand name mandatory, logo optional) and the video project copies it, so
-- every video built from that series opens with the welcome frame, carries the brand-name
-- watermark in the top-right corner and closes with the "Like & Follow" frame.

ALTER TABLE content_series
    ADD COLUMN branding_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN brand_name          VARCHAR(80),
    ADD COLUMN brand_logo_asset_id UUID REFERENCES media_assets (id) ON DELETE SET NULL;

ALTER TABLE video_projects
    ADD COLUMN branding_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN brand_name          VARCHAR(80),
    ADD COLUMN brand_logo_asset_id UUID REFERENCES media_assets (id) ON DELETE SET NULL;
