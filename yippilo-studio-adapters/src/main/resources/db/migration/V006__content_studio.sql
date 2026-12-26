-- V006: content studio — niches, content series, topics, scripts, immutable script versions,
-- versioned prompt templates and platform metadata (FR-CONT-001..012).

CREATE TABLE niches (
    id           UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    name         VARCHAR(120) NOT NULL,
    description  TEXT,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX niches_workspace_name_idx ON niches (workspace_id, lower(name));
CREATE INDEX niches_workspace_idx ON niches (workspace_id);

CREATE TABLE content_series (
    id                       UUID PRIMARY KEY,
    workspace_id             UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    project_id               UUID NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    name                     VARCHAR(160) NOT NULL,
    niche_id                 UUID REFERENCES niches (id) ON DELETE SET NULL,
    language                 VARCHAR(64) NOT NULL,
    tone                     VARCHAR(80) NOT NULL,
    audience                 VARCHAR(200) NOT NULL DEFAULT '',
    target_duration_seconds  INT NOT NULL CHECK (target_duration_seconds BETWEEN 10 AND 3600),
    aspect_ratio             VARCHAR(8) NOT NULL CHECK (aspect_ratio IN ('9:16', '16:9', '1:1')),
    visual_style             VARCHAR(120) NOT NULL,
    narration_voice          VARCHAR(160) NOT NULL DEFAULT '',
    automation_enabled       BOOLEAN NOT NULL DEFAULT FALSE,
    approval_mode            VARCHAR(32) NOT NULL,
    schedule                 JSONB NOT NULL DEFAULT '{}'::jsonb,
    budget                   JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX content_series_workspace_name_idx
    ON content_series (workspace_id, lower(name));
CREATE INDEX content_series_workspace_created_idx
    ON content_series (workspace_id, created_at DESC);
CREATE INDEX content_series_project_idx ON content_series (project_id);
CREATE INDEX content_series_niche_idx ON content_series (niche_id);

CREATE TABLE topics (
    id           UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    series_id    UUID NOT NULL REFERENCES content_series (id) ON DELETE CASCADE,
    title        VARCHAR(240) NOT NULL,
    angle        VARCHAR(200) NOT NULL DEFAULT '',
    score        INT NOT NULL DEFAULT 0 CHECK (score BETWEEN 0 AND 100),
    status       VARCHAR(16) NOT NULL DEFAULT 'IDEA',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Duplicate prevention is scoped to the series (FR-CONT-007); the database is the final guard.
CREATE UNIQUE INDEX topics_series_title_lower_idx ON topics (series_id, lower(title));
CREATE INDEX topics_series_created_idx ON topics (series_id, created_at DESC, id);
CREATE INDEX topics_workspace_idx ON topics (workspace_id);
CREATE TABLE scripts (
    id                          UUID PRIMARY KEY,
    workspace_id                UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    series_id                   UUID NOT NULL REFERENCES content_series (id) ON DELETE CASCADE,
    topic_id                    UUID NOT NULL REFERENCES topics (id) ON DELETE CASCADE,
    title                       VARCHAR(240) NOT NULL,
    body                        TEXT NOT NULL,
    version                     INT NOT NULL DEFAULT 1 CHECK (version >= 1),
    status                      VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    word_count                  INT NOT NULL DEFAULT 0 CHECK (word_count >= 0),
    estimated_duration_seconds  INT NOT NULL DEFAULT 0 CHECK (estimated_duration_seconds >= 0),
    platform_metadata           JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A topic produces at most one script; regenerating requires a new topic.
CREATE UNIQUE INDEX scripts_topic_idx ON scripts (topic_id);
CREATE INDEX scripts_series_created_idx ON scripts (series_id, created_at DESC, id);
CREATE INDEX scripts_workspace_idx ON scripts (workspace_id);
CREATE INDEX scripts_workspace_status_idx ON scripts (workspace_id, status);

CREATE TABLE script_versions (
    id                          UUID PRIMARY KEY,
    script_id                   UUID NOT NULL REFERENCES scripts (id) ON DELETE CASCADE,
    version                     INT NOT NULL CHECK (version >= 1),
    note                        VARCHAR(200) NOT NULL,
    body                        TEXT NOT NULL,
    word_count                  INT NOT NULL CHECK (word_count >= 0),
    estimated_duration_seconds  INT NOT NULL CHECK (estimated_duration_seconds >= 0),
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX script_versions_script_version_idx
    ON script_versions (script_id, version);
CREATE INDEX script_versions_script_created_idx
    ON script_versions (script_id, created_at DESC);

CREATE TABLE prompt_templates (
    id             UUID PRIMARY KEY,
    workspace_id   UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    template_key   VARCHAR(80) NOT NULL,
    kind           VARCHAR(16) NOT NULL,
    active_version INT NOT NULL CHECK (active_version >= 1),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX prompt_templates_workspace_key_idx
    ON prompt_templates (workspace_id, template_key);
CREATE INDEX prompt_templates_workspace_idx ON prompt_templates (workspace_id);

CREATE TABLE prompt_versions (
    id          UUID PRIMARY KEY,
    template_id UUID NOT NULL REFERENCES prompt_templates (id) ON DELETE CASCADE,
    version     INT NOT NULL CHECK (version >= 1),
    content     TEXT NOT NULL,
    created_by  UUID REFERENCES users (id),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX prompt_versions_template_version_idx
    ON prompt_versions (template_id, version);
CREATE INDEX prompt_versions_template_idx
    ON prompt_versions (template_id, created_at DESC);

