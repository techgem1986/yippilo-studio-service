-- Platform-wide Google Cloud billing access for provider billing reports (single row).
CREATE TABLE google_cloud_billing (
    id                        SMALLINT PRIMARY KEY CHECK (id = 1),
    encrypted_service_account BYTEA NOT NULL,
    key_version               VARCHAR(32) NOT NULL,
    client_email              VARCHAR(320) NOT NULL,
    project_id                VARCHAR(63) NOT NULL,
    export_table              VARCHAR(2100) NOT NULL,
    updated_by                UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT now()
);
