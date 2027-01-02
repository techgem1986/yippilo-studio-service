CREATE TABLE automation_retry_history (
    run_id UUID NOT NULL REFERENCES automation_runs(id) ON DELETE CASCADE,
    attempt_number INTEGER NOT NULL,
    requested_by UUID NOT NULL REFERENCES users(id),
    previous_note VARCHAR(1000),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (run_id, attempt_number)
);
