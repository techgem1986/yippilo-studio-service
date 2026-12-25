-- V001: foundation tables shared by every feature, plus the Spring Session JDBC schema.
-- Flyway owns the schema; Hibernate schema mutation is disabled.

CREATE TABLE system_settings (
    setting_key   VARCHAR(120) PRIMARY KEY,
    setting_value JSONB NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE audit_logs (
    id            UUID PRIMARY KEY,
    workspace_id  UUID,
    actor_user_id UUID,
    action        VARCHAR(120) NOT NULL,
    entity_type   VARCHAR(80),
    entity_id     VARCHAR(120),
    detail        JSONB,
    request_id    VARCHAR(80),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX audit_logs_workspace_created_idx ON audit_logs (workspace_id, created_at DESC);

CREATE TABLE notifications (
    id           UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    level        VARCHAR(16) NOT NULL,
    title        VARCHAR(200) NOT NULL,
    body         TEXT NOT NULL,
    read         BOOLEAN NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX notifications_workspace_created_idx ON notifications (workspace_id, created_at DESC);

CREATE TABLE background_jobs (
    id              UUID PRIMARY KEY,
    workspace_id    UUID NOT NULL,
    job_type        VARCHAR(64) NOT NULL,
    queue           VARCHAR(80) NOT NULL,
    status          VARCHAR(24) NOT NULL,
    progress        INT NOT NULL DEFAULT 0,
    entity_id       UUID,
    idempotency_key VARCHAR(200) UNIQUE,
    message         TEXT,
    error_detail    TEXT,
    attempts        INT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX background_jobs_workspace_status_idx ON background_jobs (workspace_id, status);
CREATE INDEX background_jobs_status_updated_idx ON background_jobs (status, updated_at);

-- Spring Session JDBC schema (spring-session-jdbc 4.2.0 schema-postgresql.sql).
CREATE TABLE spring_session (
    primary_id            CHAR(36) NOT NULL,
    session_id            CHAR(36) NOT NULL,
    creation_time         BIGINT NOT NULL,
    last_access_time      BIGINT NOT NULL,
    max_inactive_interval INT NOT NULL,
    expiry_time           BIGINT NOT NULL,
    principal_name        VARCHAR(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);

CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL,
    attribute_name     VARCHAR(200) NOT NULL,
    attribute_bytes    BYTEA NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id) ON DELETE CASCADE
);
