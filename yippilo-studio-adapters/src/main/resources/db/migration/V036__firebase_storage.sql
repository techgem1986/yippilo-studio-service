-- Firebase Storage staging for Instagram/Facebook publishing (single row). It replaces the
-- media-delivery configuration (public storage URL / studio relay).
CREATE TABLE firebase_storage (
    id                        SMALLINT PRIMARY KEY CHECK (id = 1),
    encrypted_service_account BYTEA NOT NULL,
    key_version               VARCHAR(32) NOT NULL,
    client_email              VARCHAR(320) NOT NULL,
    project_id                VARCHAR(63) NOT NULL,
    bucket                    VARCHAR(222) NOT NULL,
    updated_by                UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT now()
);

DROP TABLE media_delivery_config;
