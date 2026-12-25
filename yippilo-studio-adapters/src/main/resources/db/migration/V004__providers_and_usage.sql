-- V004: AI provider hub, encrypted workspace credentials, model registry, task routing,
-- spending limits, spend reservations and generation usage records (FR-AI-001..015, FR-BILL-001/002/007/008).

CREATE TABLE ai_providers (
    id                     UUID PRIMARY KEY,
    provider_code          VARCHAR(64) NOT NULL,
    provider_name          VARCHAR(120) NOT NULL,
    vendor                 VARCHAR(120) NOT NULL DEFAULT '',
    base_url               TEXT NOT NULL,
    auth_type              VARCHAR(16) NOT NULL DEFAULT 'API_KEY',
    enabled                BOOLEAN NOT NULL DEFAULT TRUE,
    custom_endpoint        BOOLEAN NOT NULL DEFAULT FALSE,
    supported_capabilities JSONB NOT NULL DEFAULT '[]'::jsonb,
    health                 VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    health_latency_ms      INT,
    health_checked_at      TIMESTAMPTZ,
    health_detail          TEXT,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX ai_providers_code_idx ON ai_providers (provider_code);
CREATE INDEX ai_providers_enabled_idx ON ai_providers (enabled);

CREATE TABLE provider_credentials (
    id                     UUID PRIMARY KEY,
    workspace_id           UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    provider_id            UUID NOT NULL REFERENCES ai_providers (id) ON DELETE CASCADE,
    credential_name        VARCHAR(120) NOT NULL,
    billing_mode           VARCHAR(16) NOT NULL,
    encrypted_secret       BYTEA NOT NULL,
    masked_secret          VARCHAR(64) NOT NULL,
    encryption_key_version VARCHAR(32) NOT NULL,
    validation_status      VARCHAR(16) NOT NULL DEFAULT 'UNVALIDATED',
    last_validated_at      TIMESTAMPTZ,
    enabled                BOOLEAN NOT NULL DEFAULT TRUE,
    created_by             UUID REFERENCES users (id),
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX provider_credentials_workspace_idx ON provider_credentials (workspace_id);
CREATE INDEX provider_credentials_workspace_provider_idx
    ON provider_credentials (workspace_id, provider_id);
CREATE UNIQUE INDEX provider_credentials_workspace_provider_name_idx
    ON provider_credentials (workspace_id, provider_id, lower(credential_name));

CREATE TABLE provider_models (
    id                  UUID PRIMARY KEY,
    provider_id         UUID NOT NULL REFERENCES ai_providers (id) ON DELETE CASCADE,
    external_model_id   VARCHAR(200) NOT NULL,
    display_name        VARCHAR(200) NOT NULL,
    model_type          VARCHAR(16) NOT NULL,
    capabilities        JSONB NOT NULL DEFAULT '[]'::jsonb,
    capabilities_source VARCHAR(16) NOT NULL,
    pricing_metadata    JSONB NOT NULL DEFAULT '{}'::jsonb,
    enabled             BOOLEAN NOT NULL DEFAULT TRUE,
    latency_ms          INT,
    discovered_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX provider_models_provider_external_idx
    ON provider_models (provider_id, external_model_id);
CREATE INDEX provider_models_provider_idx ON provider_models (provider_id);
CREATE INDEX provider_models_enabled_idx ON provider_models (enabled);

CREATE TABLE task_model_mappings (
    task              VARCHAR(40) PRIMARY KEY,
    model_id          UUID REFERENCES provider_models (id) ON DELETE SET NULL,
    fallback_model_id UUID REFERENCES provider_models (id) ON DELETE SET NULL,
    timeout_seconds   INT NOT NULL DEFAULT 60,
    max_retries       INT NOT NULL DEFAULT 1,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE budget_limits (
    id           UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    scope        VARCHAR(16) NOT NULL,
    target_id    UUID,
    period       VARCHAR(12) NOT NULL,
    amount       NUMERIC(14, 6) NOT NULL CHECK (amount >= 0),
    currency     VARCHAR(3) NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE NULLS NOT DISTINCT (workspace_id, scope, target_id, period)
);

CREATE INDEX budget_limits_workspace_idx ON budget_limits (workspace_id);


CREATE TABLE spend_reservations (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    credential_id   UUID NOT NULL REFERENCES provider_credentials (id) ON DELETE CASCADE,
    provider_id     UUID NOT NULL,
    model_id        UUID,
    series_id       UUID,
    task            VARCHAR(40) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    currency        VARCHAR(3) NOT NULL,
    reserved_amount NUMERIC(14, 6) NOT NULL CHECK (reserved_amount >= 0),
    settled_amount  NUMERIC(14, 6),
    state           VARCHAR(16) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX spend_reservations_idempotency_idx ON spend_reservations (idempotency_key);
CREATE INDEX spend_reservations_credential_state_created_idx
    ON spend_reservations (credential_id, state, created_at);
CREATE INDEX spend_reservations_workspace_state_created_idx
    ON spend_reservations (workspace_id, state, created_at);
CREATE INDEX spend_reservations_series_state_created_idx
    ON spend_reservations (series_id, state, created_at);

CREATE TABLE generation_usage (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    credential_id   UUID,
    provider_id     UUID NOT NULL,
    model_id        UUID,
    task            VARCHAR(40) NOT NULL,
    billing_mode    VARCHAR(16) NOT NULL,
    status          VARCHAR(16) NOT NULL,
    failure_class   VARCHAR(32),
    input_tokens    INT,
    output_tokens   INT,
    quantity        NUMERIC(14, 4),
    unit            VARCHAR(24),
    estimated_cost  NUMERIC(14, 6) NOT NULL DEFAULT 0,
    actual_cost     NUMERIC(14, 6),
    cost_type       VARCHAR(16) NOT NULL,
    usage_source    VARCHAR(32) NOT NULL,
    currency        VARCHAR(3) NOT NULL,
    idempotency_key VARCHAR(200),
    reservation_id  UUID,
    request_id      VARCHAR(80),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX generation_usage_reservation_idx
    ON generation_usage (reservation_id) WHERE reservation_id IS NOT NULL;
CREATE INDEX generation_usage_workspace_created_idx
    ON generation_usage (workspace_id, created_at DESC);
CREATE INDEX generation_usage_workspace_provider_created_idx
    ON generation_usage (workspace_id, provider_id, created_at DESC);
CREATE INDEX generation_usage_credential_created_idx
    ON generation_usage (credential_id, created_at DESC);

CREATE TABLE provider_balance_snapshots (
    id            UUID PRIMARY KEY,
    workspace_id  UUID NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    provider_id   UUID NOT NULL,
    credential_id UUID NOT NULL,
    balance       NUMERIC(14, 4),
    unit          VARCHAR(24),
    currency      VARCHAR(3),
    detail        TEXT,
    captured_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX provider_balance_snapshots_workspace_provider_idx
    ON provider_balance_snapshots (workspace_id, provider_id, captured_at DESC);
