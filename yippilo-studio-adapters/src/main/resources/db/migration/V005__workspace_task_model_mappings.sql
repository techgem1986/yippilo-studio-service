-- Task-to-model routing is workspace-scoped. Existing rows are copied to each
-- workspace so an upgrade does not silently change or remove routing defaults.
ALTER TABLE task_model_mappings
    ADD COLUMN workspace_id UUID REFERENCES workspaces (id) ON DELETE CASCADE;
ALTER TABLE task_model_mappings DROP CONSTRAINT task_model_mappings_pkey;

INSERT INTO task_model_mappings (
    workspace_id, task, model_id, fallback_model_id, timeout_seconds, max_retries, updated_at
)
SELECT w.id, m.task, m.model_id, m.fallback_model_id, m.timeout_seconds, m.max_retries, m.updated_at
FROM workspaces w
CROSS JOIN task_model_mappings m
WHERE m.workspace_id IS NULL;

DELETE FROM task_model_mappings WHERE workspace_id IS NULL;

ALTER TABLE task_model_mappings
    ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE task_model_mappings
    ADD PRIMARY KEY (workspace_id, task);

CREATE INDEX task_model_mappings_workspace_idx
    ON task_model_mappings (workspace_id);
