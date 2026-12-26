-- V010: media library — asset metadata, immutable versions and provenance (FR-MEDIA-001..011).
-- Binary content lives in SeaweedFS S3 object storage; PostgreSQL stores metadata and object keys
-- only (SRS §6.3 rule 8). Provenance is mandatory on every asset and version.

CREATE TABLE media_assets (
    id               UUID PRIMARY KEY,
    workspace_id     UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    kind             VARCHAR(16) NOT NULL,
    label            VARCHAR(160) NOT NULL,
    prompt           TEXT NOT NULL DEFAULT '',
    provider_id      UUID REFERENCES ai_providers (id) ON DELETE SET NULL,
    model_id         UUID REFERENCES provider_models (id) ON DELETE SET NULL,
    source           VARCHAR(16) NOT NULL,
    licensing        VARCHAR(200),
    attribution      VARCHAR(500),
    provenance       TEXT NOT NULL,
    content_type     VARCHAR(120) NOT NULL,
    size_bytes       BIGINT NOT NULL CHECK (size_bytes >= 0),
    width            INT,
    height           INT,
    duration_seconds NUMERIC(10, 3),
    cost_usd         NUMERIC(14, 6) NOT NULL DEFAULT 0 CHECK (cost_usd >= 0),
    cost_type        VARCHAR(16) NOT NULL DEFAULT 'ESTIMATED',
    current_version  INT NOT NULL DEFAULT 1 CHECK (current_version >= 1),
    series_id        UUID REFERENCES content_series (id) ON DELETE SET NULL,
    script_id        UUID REFERENCES scripts (id) ON DELETE SET NULL,
    scene_id         UUID,
    created_by       UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX media_assets_workspace_created_idx
    ON media_assets (workspace_id, created_at DESC, id);
CREATE INDEX media_assets_workspace_kind_idx
    ON media_assets (workspace_id, kind, created_at DESC);
CREATE INDEX media_assets_series_idx ON media_assets (series_id);
CREATE INDEX media_assets_script_idx ON media_assets (script_id);

CREATE TABLE media_asset_versions (
    id              UUID PRIMARY KEY,
    asset_id        UUID NOT NULL REFERENCES media_assets (id) ON DELETE CASCADE,
    version         INT NOT NULL CHECK (version >= 1),
    object_key      TEXT NOT NULL,
    content_type    VARCHAR(120) NOT NULL,
    size_bytes      BIGINT NOT NULL CHECK (size_bytes >= 0),
    checksum_sha256 CHAR(64) NOT NULL,
    provenance      TEXT NOT NULL,
    licensing       VARCHAR(200),
    attribution     VARCHAR(500),
    metadata        JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_by      UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX media_asset_versions_asset_version_idx
    ON media_asset_versions (asset_id, version);
CREATE UNIQUE INDEX media_asset_versions_object_key_idx
    ON media_asset_versions (object_key);
CREATE INDEX media_asset_versions_asset_created_idx
    ON media_asset_versions (asset_id, created_at DESC);
