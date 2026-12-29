-- V016: platform-level social OAuth app credentials. In a multi-tenant deployment one app per
-- provider (Google, Meta) serves every workspace; the secret is stored encrypted at rest and the
-- deployment's environment configuration takes precedence when it is present.

CREATE TABLE social_oauth_apps (
    provider                VARCHAR(32) PRIMARY KEY CHECK (provider IN ('google', 'meta')),
    client_id               VARCHAR(255) NOT NULL,
    encrypted_client_secret BYTEA NOT NULL,
    secret_key_version      VARCHAR(32) NOT NULL,
    updated_by              UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);