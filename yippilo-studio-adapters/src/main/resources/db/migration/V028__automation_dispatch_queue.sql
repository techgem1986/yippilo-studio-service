CREATE TABLE automation_dispatch_queue (
    run_id UUID PRIMARY KEY REFERENCES automation_runs (id) ON DELETE CASCADE,
    state VARCHAR(16) NOT NULL CHECK (state IN ('PENDING', 'STARTED', 'FINISHED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ
);

CREATE INDEX automation_dispatch_pending_idx
    ON automation_dispatch_queue (created_at, run_id) WHERE state = 'PENDING';

-- Existing in-flight runs may already have made paid calls. Never start them again automatically.
INSERT INTO automation_dispatch_queue (run_id, state, created_at, started_at)
SELECT id, 'STARTED', started_at, started_at
FROM automation_runs WHERE outcome = 'RUNNING';
