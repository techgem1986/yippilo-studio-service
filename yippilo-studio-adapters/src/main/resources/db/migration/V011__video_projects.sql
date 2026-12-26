-- V011: video projects, scene manifest and immutable render attempts (FR-VID-001..016).
-- The scene manifest is the rendering source of truth; render binaries live in object storage.

CREATE TABLE video_projects (
    id                UUID PRIMARY KEY,
    workspace_id      UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    series_id         UUID REFERENCES content_series (id) ON DELETE SET NULL,
    script_id         UUID REFERENCES scripts (id) ON DELETE SET NULL,
    title             VARCHAR(200) NOT NULL,
    production_status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    aspect_ratio      VARCHAR(8) NOT NULL DEFAULT '9:16'
                      CHECK (aspect_ratio IN ('9:16', '16:9', '1:1')),
    resolution        VARCHAR(8) NOT NULL DEFAULT '1080p'
                      CHECK (resolution IN ('720p', '1080p')),
    fps               INT NOT NULL DEFAULT 30 CHECK (fps IN (24, 30)),
    manifest_revision INT NOT NULL DEFAULT 1 CHECK (manifest_revision >= 1),
    music_track_id    UUID REFERENCES media_assets (id) ON DELETE SET NULL,
    narration_track_id UUID REFERENCES media_assets (id) ON DELETE SET NULL,
    subtitle_style    VARCHAR(24) NOT NULL DEFAULT 'CAPTION_BLOCK',
    brand_watermark   BOOLEAN NOT NULL DEFAULT FALSE,
    created_by        UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX video_projects_workspace_updated_idx
    ON video_projects (workspace_id, updated_at DESC, id);
CREATE INDEX video_projects_script_idx ON video_projects (script_id);

CREATE TABLE video_scenes (
    id               UUID PRIMARY KEY,
    project_id       UUID NOT NULL REFERENCES video_projects (id) ON DELETE CASCADE,
    scene_number     INT NOT NULL CHECK (scene_number >= 1),
    visual_type      VARCHAR(16) NOT NULL DEFAULT 'IMAGE' CHECK (visual_type IN ('IMAGE', 'VIDEO')),
    asset_id         UUID REFERENCES media_assets (id) ON DELETE SET NULL,
    duration_seconds NUMERIC(8, 2) NOT NULL CHECK (duration_seconds >= 0.5 AND duration_seconds <= 600),
    motion_effect    VARCHAR(24) NOT NULL DEFAULT 'NONE',
    transition       VARCHAR(16) NOT NULL DEFAULT 'CUT',
    narration        TEXT NOT NULL DEFAULT '',
    subtitle         TEXT NOT NULL DEFAULT '',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX video_scenes_project_number_idx ON video_scenes (project_id, scene_number);
CREATE INDEX video_scenes_project_idx ON video_scenes (project_id);
CREATE INDEX video_scenes_asset_idx ON video_scenes (asset_id);

CREATE TABLE video_renders (
    id                     UUID PRIMARY KEY,
    project_id             UUID NOT NULL REFERENCES video_projects (id) ON DELETE CASCADE,
    workspace_id           UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    version                INT NOT NULL CHECK (version >= 1),
    status                 VARCHAR(16) NOT NULL,
    manifest_revision      INT NOT NULL CHECK (manifest_revision >= 1),
    quality                VARCHAR(16) NOT NULL DEFAULT 'STANDARD',
    aspect_ratio           VARCHAR(8) NOT NULL,
    resolution             VARCHAR(8) NOT NULL,
    fps                    INT NOT NULL,
    renderer               VARCHAR(16) NOT NULL DEFAULT 'FFMPEG',
    job_id                 UUID,
    retried_from_render_id UUID REFERENCES video_renders (id) ON DELETE SET NULL,
    output_object_key      TEXT,
    thumbnail_object_key   TEXT,
    output_content_type    VARCHAR(80),
    output_size_bytes      BIGINT,
    duration_seconds       NUMERIC(10, 3),
    failed_reason          TEXT,
    started_at             TIMESTAMPTZ,
    finished_at            TIMESTAMPTZ,
    created_by             UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX video_renders_project_version_idx ON video_renders (project_id, version);
CREATE INDEX video_renders_project_created_idx ON video_renders (project_id, created_at DESC);
CREATE INDEX video_renders_job_idx ON video_renders (job_id);
CREATE INDEX video_renders_workspace_idx ON video_renders (workspace_id);
CREATE INDEX video_renders_status_idx ON video_renders (status);
