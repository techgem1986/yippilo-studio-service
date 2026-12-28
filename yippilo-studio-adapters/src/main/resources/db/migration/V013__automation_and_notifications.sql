-- Phase 8: per-series automation, run history and persisted notifications (FR-AUTO-001..012).

CREATE TABLE automation_configs (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    series_id           UUID NOT NULL REFERENCES content_series (id) ON DELETE CASCADE,
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,
    paused              BOOLEAN NOT NULL DEFAULT FALSE,
    frequency           VARCHAR(16) NOT NULL,
    time_of_day         VARCHAR(5) NOT NULL,
    days_of_week        VARCHAR(32) NOT NULL DEFAULT '',
    timezone            VARCHAR(64) NOT NULL,
    destinations        VARCHAR(128) NOT NULL DEFAULT '',
    auto_publish        BOOLEAN NOT NULL DEFAULT TRUE,
    script_approval     VARCHAR(16) NOT NULL,
    video_approval      VARCHAR(16) NOT NULL,
    publishing_approval VARCHAR(16) NOT NULL,
    budget              JSONB NOT NULL DEFAULT '{}'::jsonb,
    next_run_at         TIMESTAMPTZ,
    last_run_at         TIMESTAMPTZ,
    pause_reason        VARCHAR(500),
    created_by          UUID REFERENCES users (id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT automation_frequency_check CHECK (frequency IN ('DAILY', 'WEEKLY')),
    CONSTRAINT automation_approval_check CHECK (
        script_approval IN ('MANUAL', 'AUTOMATIC')
        AND video_approval IN ('MANUAL', 'AUTOMATIC')
        AND publishing_approval IN ('MANUAL', 'AUTOMATIC'))
);

-- One automation per series (FR-AUTO-001) and a due-scan index used by the scheduler.
CREATE UNIQUE INDEX automation_configs_series_uq ON automation_configs (series_id);
CREATE INDEX automation_configs_due_idx ON automation_configs (next_run_at)
    WHERE enabled = TRUE AND paused = FALSE;

CREATE TABLE automation_runs (
    id                UUID PRIMARY KEY,
    workspace_id      UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    config_id         UUID NOT NULL REFERENCES automation_configs (id) ON DELETE CASCADE,
    series_id         UUID NOT NULL,
    scheduled_for     TIMESTAMPTZ NOT NULL,
    started_at        TIMESTAMPTZ NOT NULL,
    trigger           VARCHAR(32) NOT NULL,
    outcome           VARCHAR(16) NOT NULL,
    stage             VARCHAR(32) NOT NULL,
    produced_script_id UUID,
    produced_video_id UUID,
    note              VARCHAR(1000),
    finished_at       TIMESTAMPTZ,
    CONSTRAINT automation_run_outcome_check CHECK (outcome IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    -- A slot runs at most once, even if a tick is retried or a worker restarts mid-run.
    CONSTRAINT automation_runs_slot_uq UNIQUE (config_id, scheduled_for)
);

CREATE INDEX automation_runs_workspace_started_idx
    ON automation_runs (workspace_id, started_at DESC);
CREATE INDEX automation_runs_series_started_idx ON automation_runs (series_id, started_at DESC);
CREATE INDEX automation_runs_running_idx ON automation_runs (outcome) WHERE outcome = 'RUNNING';

-- Notification listing filters on unread state (FR-AUTO-012).
CREATE INDEX notifications_workspace_unread_idx ON notifications (workspace_id, read);
