-- V015: provider registries and discovered models are workspace-owned (FR-WS-004).
--
-- Before this migration ai_providers and provider_models were a shared catalog: every workspace
-- saw every provider (including another workspace's custom endpoint), that provider's last health
-- probe and every model any workspace had discovered. Providers, their health snapshot and their
-- models now belong to exactly one workspace. The existing shared rows are fanned out to the
-- workspaces that could see them and every workspace-scoped reference is repointed before the
-- shared rows are dropped.

ALTER TABLE ai_providers
    ADD COLUMN workspace_id UUID REFERENCES workspaces (id) ON DELETE CASCADE;
ALTER TABLE provider_models
    ADD COLUMN workspace_id UUID REFERENCES workspaces (id) ON DELETE CASCADE;

-- The catalog was unique by code across all workspaces; from now on it is unique per workspace.
DROP INDEX IF EXISTS ai_providers_code_idx;

-- 1. Plan the per-workspace copies of the shared provider rows.
--    Built-in catalog entries are copied into every workspace that did not remove them; custom
--    endpoints belong only to the workspace(s) holding credentials for them, and a custom endpoint
--    nobody references stays with the oldest workspace so the registration is not lost.
CREATE TABLE provider_clone_plan (
    workspace_id    UUID NOT NULL,
    old_provider_id UUID NOT NULL,
    new_provider_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, old_provider_id)
);

INSERT INTO provider_clone_plan (workspace_id, old_provider_id, new_provider_id)
SELECT w.id, p.id, gen_random_uuid()
FROM workspaces w
JOIN ai_providers p ON p.workspace_id IS NULL
WHERE (
        NOT p.custom_endpoint
        AND NOT EXISTS (
            SELECT 1 FROM provider_catalog_removals r
            WHERE r.workspace_id = w.id AND r.provider_code = p.provider_code
        )
    )
   OR EXISTS (
        SELECT 1 FROM provider_credentials c
        WHERE c.provider_id = p.id AND c.workspace_id = w.id
    );

INSERT INTO provider_clone_plan (workspace_id, old_provider_id, new_provider_id)
SELECT owner.id, p.id, gen_random_uuid()
FROM ai_providers p
CROSS JOIN LATERAL (SELECT id FROM workspaces ORDER BY created_at, id LIMIT 1) AS owner
WHERE p.workspace_id IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM provider_clone_plan plan WHERE plan.old_provider_id = p.id
  );

-- 2. Copy the provider rows. Health is per workspace, so every copy starts UNKNOWN.
INSERT INTO ai_providers (id, workspace_id, provider_code, provider_name, vendor, base_url,
                          auth_type, enabled, custom_endpoint, supported_capabilities, health,
                          health_latency_ms, health_checked_at, health_detail, created_at,
                          updated_at)
SELECT plan.new_provider_id, plan.workspace_id, p.provider_code, p.provider_name, p.vendor,
       p.base_url, p.auth_type, p.enabled, p.custom_endpoint, p.supported_capabilities,
       'UNKNOWN', NULL, NULL, NULL, p.created_at, now()
FROM provider_clone_plan plan
JOIN ai_providers p ON p.id = plan.old_provider_id;
-- 3. Plan the per-workspace copies of discovered models. A workspace keeps the models of a
--    provider it holds credentials for plus any model its task routing points at; a custom
--    endpoint without credentials keeps its models with the workspace that inherited it.
CREATE TABLE model_clone_plan (
    workspace_id    UUID NOT NULL,
    old_model_id    UUID NOT NULL,
    new_model_id    UUID NOT NULL,
    new_provider_id UUID NOT NULL,
    PRIMARY KEY (workspace_id, old_model_id)
);

INSERT INTO model_clone_plan (workspace_id, old_model_id, new_model_id, new_provider_id)
SELECT plan.workspace_id, m.id, gen_random_uuid(), plan.new_provider_id
FROM provider_clone_plan plan
JOIN provider_models m
  ON m.provider_id = plan.old_provider_id AND m.workspace_id IS NULL
WHERE EXISTS (
        SELECT 1 FROM provider_credentials c
        WHERE c.provider_id = plan.old_provider_id AND c.workspace_id = plan.workspace_id
    )
   OR EXISTS (
        SELECT 1 FROM task_model_mappings t
        WHERE t.workspace_id = plan.workspace_id
          AND (t.model_id = m.id OR t.fallback_model_id = m.id)
    )
   OR (
        EXISTS (
            SELECT 1 FROM ai_providers p
            WHERE p.id = plan.old_provider_id AND p.custom_endpoint
        )
        AND NOT EXISTS (
            SELECT 1 FROM provider_credentials c WHERE c.provider_id = plan.old_provider_id
        )
    );

INSERT INTO provider_models (id, workspace_id, provider_id, external_model_id, display_name,
                             model_type, capabilities, capabilities_source, pricing_metadata,
                             enabled, latency_ms, discovered_at, updated_at)
SELECT mp.new_model_id, mp.workspace_id, mp.new_provider_id, m.external_model_id, m.display_name,
       m.model_type, m.capabilities, m.capabilities_source, m.pricing_metadata, m.enabled,
       m.latency_ms, m.discovered_at, now()
FROM model_clone_plan mp
JOIN provider_models m ON m.id = mp.old_model_id;

-- 4. Repoint every workspace-scoped reference to the copy owned by that workspace.
UPDATE provider_credentials c
SET provider_id = plan.new_provider_id
FROM provider_clone_plan plan
WHERE plan.workspace_id = c.workspace_id AND plan.old_provider_id = c.provider_id;

UPDATE task_model_mappings t
SET model_id = mp.new_model_id
FROM model_clone_plan mp
WHERE mp.workspace_id = t.workspace_id AND mp.old_model_id = t.model_id;

UPDATE task_model_mappings t
SET fallback_model_id = mp.new_model_id
FROM model_clone_plan mp
WHERE mp.workspace_id = t.workspace_id AND mp.old_model_id = t.fallback_model_id;

UPDATE spend_reservations s
SET provider_id = plan.new_provider_id
FROM provider_clone_plan plan
WHERE plan.workspace_id = s.workspace_id AND plan.old_provider_id = s.provider_id;

UPDATE spend_reservations s
SET model_id = mp.new_model_id
FROM model_clone_plan mp
WHERE mp.workspace_id = s.workspace_id AND mp.old_model_id = s.model_id;
UPDATE generation_usage g
SET provider_id = plan.new_provider_id
FROM provider_clone_plan plan
WHERE plan.workspace_id = g.workspace_id AND plan.old_provider_id = g.provider_id;

UPDATE generation_usage g
SET model_id = mp.new_model_id
FROM model_clone_plan mp
WHERE mp.workspace_id = g.workspace_id AND mp.old_model_id = g.model_id;

UPDATE provider_balance_snapshots b
SET provider_id = plan.new_provider_id
FROM provider_clone_plan plan
WHERE plan.workspace_id = b.workspace_id AND plan.old_provider_id = b.provider_id;

UPDATE media_assets a
SET provider_id = plan.new_provider_id
FROM provider_clone_plan plan
WHERE plan.workspace_id = a.workspace_id AND plan.old_provider_id = a.provider_id;

UPDATE media_assets a
SET model_id = mp.new_model_id
FROM model_clone_plan mp
WHERE mp.workspace_id = a.workspace_id AND mp.old_model_id = a.model_id;

-- 5. Drop the shared rows now that no workspace references them.
DELETE FROM provider_models WHERE workspace_id IS NULL;
DELETE FROM ai_providers WHERE workspace_id IS NULL;

-- 6. Enforce ownership and per-workspace uniqueness.
ALTER TABLE ai_providers ALTER COLUMN workspace_id SET NOT NULL;
ALTER TABLE provider_models ALTER COLUMN workspace_id SET NOT NULL;

DROP INDEX IF EXISTS provider_models_provider_external_idx;
CREATE UNIQUE INDEX provider_models_workspace_provider_external_idx
    ON provider_models (workspace_id, provider_id, external_model_id);
CREATE INDEX provider_models_workspace_idx ON provider_models (workspace_id);
CREATE INDEX provider_models_workspace_provider_idx
    ON provider_models (workspace_id, provider_id);

CREATE UNIQUE INDEX ai_providers_workspace_code_idx
    ON ai_providers (workspace_id, provider_code);
CREATE INDEX ai_providers_workspace_idx ON ai_providers (workspace_id);

-- 7. `provider_catalog_removals` stays: it remembers which built-in codes a workspace removed so
--    the per-workspace seeder does not recreate them.

DROP TABLE model_clone_plan;
DROP TABLE provider_clone_plan;
