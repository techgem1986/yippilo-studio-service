-- V012: social accounts, OAuth state, media delivery, publishing jobs and attempts (FR-SOC-001..015).

CREATE TABLE oauth_states (
    state         VARCHAR(128) PRIMARY KEY,
    workspace_id  UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    user_id       UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    platform      VARCHAR(16) NOT NULL,
    code_verifier VARCHAR(128),
    redirect_uri  TEXT NOT NULL,
    account_lookup VARCHAR(64),
    expires_at    TIMESTAMPTZ NOT NULL,
    consumed_at   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX oauth_states_expires_idx ON oauth_states (expires_at);

CREATE TABLE social_accounts (
    id                   UUID PRIMARY KEY,
    workspace_id         UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    platform             VARCHAR(16) NOT NULL,
    external_account_id  VARCHAR(160) NOT NULL,
    account_name         VARCHAR(200) NOT NULL,
    account_type         VARCHAR(40) NOT NULL DEFAULT 'CHANNEL',
    authorization_status VARCHAR(16) NOT NULL,
    scopes               JSONB NOT NULL DEFAULT '[]'::jsonb,
    encrypted_access_token BYTEA NOT NULL,
    encrypted_refresh_token BYTEA,
    token_key_version    VARCHAR(32) NOT NULL,
    token_expires_at     TIMESTAMPTZ,
    connected_by         UUID REFERENCES users (id) ON DELETE SET NULL,
    last_error           TEXT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX social_accounts_workspace_platform_external_idx
    ON social_accounts (workspace_id, platform, external_account_id);
CREATE INDEX social_accounts_workspace_idx ON social_accounts (workspace_id, platform);

CREATE TABLE media_delivery_config (
    workspace_id             UUID PRIMARY KEY REFERENCES workspaces (id) ON DELETE CASCADE,
    mode                     VARCHAR(32) NOT NULL DEFAULT 'TEMPORARY_SIGNED_HOSTING',
    public_base_url          TEXT,
    signed_url_ttl_seconds   INT NOT NULL DEFAULT 900,
    reachability_verified_at TIMESTAMPTZ,
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE publishing_jobs (
    id                UUID PRIMARY KEY,
    workspace_id      UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    video_project_id  UUID NOT NULL REFERENCES video_projects (id) ON DELETE CASCADE,
    social_account_id UUID NOT NULL REFERENCES social_accounts (id) ON DELETE CASCADE,
    platform          VARCHAR(16) NOT NULL,
    scheduled_at      TIMESTAMPTZ NOT NULL,
    status            VARCHAR(20) NOT NULL,
    approval_status   VARCHAR(16) NOT NULL,
    external_post_id  VARCHAR(200),
    retry_count       INT NOT NULL DEFAULT 0,
    last_error        TEXT,
    caption           TEXT NOT NULL DEFAULT '',
    title             VARCHAR(200),
    privacy           VARCHAR(16) NOT NULL DEFAULT 'PRIVATE',
    idempotency_key   VARCHAR(200) UNIQUE,
    published_at      TIMESTAMPTZ,
    created_by        UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Duplicate prevention for active publishing work (FR-AUTO-010).
CREATE UNIQUE INDEX publishing_jobs_active_unique_idx
    ON publishing_jobs (video_project_id, social_account_id)
    WHERE status IN ('DRAFT', 'SCHEDULED', 'APPROVAL_REQUIRED', 'PUBLISHING');
CREATE INDEX publishing_jobs_workspace_scheduled_idx
    ON publishing_jobs (workspace_id, scheduled_at, id);
CREATE INDEX publishing_jobs_status_scheduled_idx ON publishing_jobs (status, scheduled_at);
CREATE INDEX publishing_jobs_account_idx ON publishing_jobs (social_account_id);

CREATE TABLE publishing_attempts (
    id              UUID PRIMARY KEY,
    job_id          UUID NOT NULL REFERENCES publishing_jobs (id) ON DELETE CASCADE,
    attempt_number  INT NOT NULL CHECK (attempt_number >= 1),
    status          VARCHAR(16) NOT NULL,
    external_post_id VARCHAR(200),
    detail          TEXT,
    started_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ
);

CREATE UNIQUE INDEX publishing_attempts_job_attempt_idx ON publishing_attempts (job_id, attempt_number);

CREATE TABLE engagement_snapshots (
    id             UUID PRIMARY KEY,
    workspace_id   UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    job_id         UUID NOT NULL REFERENCES publishing_jobs (id) ON DELETE CASCADE,
    platform       VARCHAR(16) NOT NULL,
    views          BIGINT,
    watch_minutes  NUMERIC(14, 3),
    likes          BIGINT,
    comments       BIGINT,
    shares         BIGINT,
    detail         JSONB NOT NULL DEFAULT '{}'::jsonb,
    captured_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX engagement_snapshots_workspace_captured_idx
    ON engagement_snapshots (workspace_id, captured_at DESC);
CREATE INDEX engagement_snapshots_job_idx ON engagement_snapshots (job_id);