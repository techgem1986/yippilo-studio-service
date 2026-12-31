-- V020: remove the workspace concept.
--
-- Every account becomes its own scope (persona 1) and the AI provider hub becomes a single global
-- registry owned by the administrator (persona 2). Design notes:
--   * Per-user data owned by a workspace is attributed to the workspace owner (D1). Team
--     workspaces are recorded in audit_logs before they are dropped.
--   * Global tables keep one canonical row per natural key. Duplicate credentials are disabled but
--     never deleted, and their ciphertext stays decryptable through aad_scope_id (D3).
--   * Index/constraint names that still contain "workspace" are left untouched: they are labels on
--     the renamed user_id column and are only cosmetic.

-- ---------------------------------------------------------------------------------------------
-- 0. Account profile defaults that used to live on the workspace.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS timezone VARCHAR(64) NOT NULL DEFAULT 'UTC',
    ADD COLUMN IF NOT EXISTS currency VARCHAR(3) NOT NULL DEFAULT 'USD';

UPDATE users u
SET timezone = w.timezone,
    currency = w.currency
FROM (
    SELECT DISTINCT ON (owner_id) owner_id, timezone, currency
    FROM workspaces
    ORDER BY owner_id, created_at, id
) w
WHERE w.owner_id = u.id;

-- Record team workspaces whose shared data is collapsed onto the owner (audit trail for D1).
INSERT INTO audit_logs (id, workspace_id, actor_user_id, action, entity_type, entity_id, detail, request_id)
SELECT gen_random_uuid(),
       w.owner_id,
       w.owner_id,
       'WORKSPACE_COLLAPSED_TO_OWNER',
       'workspace',
       w.id::text,
       jsonb_build_object(
           'workspaceName', w.name,
           'workspaceType', w.workspace_type,
           'members', (SELECT count(*) FROM workspace_members m WHERE m.workspace_id = w.id)),
       'migration-V020'
FROM workspaces w
WHERE w.workspace_type = 'TEAM';

-- ---------------------------------------------------------------------------------------------
-- 1. Legacy AAD scope for encrypted secrets. Provider credentials and social tokens were
--    encrypted with an AAD bound to the workspace id; keeping the scope lets them decrypt until
--    the re-encryption runner rewrites them with the new AAD.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE provider_credentials ADD COLUMN aad_scope_id UUID;
UPDATE provider_credentials SET aad_scope_id = workspace_id;

ALTER TABLE social_accounts ADD COLUMN aad_scope_id UUID;
UPDATE social_accounts SET aad_scope_id = workspace_id;

-- ---------------------------------------------------------------------------------------------
-- 2. Drop every foreign key that targets workspaces(id).
-- ---------------------------------------------------------------------------------------------
DO $$
DECLARE
    fk record;
BEGIN
    FOR fk IN
        SELECT con.conrelid::regclass AS tbl, con.conname
        FROM pg_constraint con
        WHERE con.contype = 'f'
          AND con.confrelid = 'workspaces'::regclass
    LOOP
        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', fk.tbl, fk.conname);
    END LOOP;
END $$;

-- ---------------------------------------------------------------------------------------------
-- 3. Merge per-user tables whose uniqueness constraint was scoped to the workspace. Conflicts
--    are resolved deterministically before the column is renamed.
-- ---------------------------------------------------------------------------------------------

-- 3.1 content_series: resolve duplicate (owner, lower(name)) across one owner's workspaces.
DROP INDEX IF EXISTS content_series_workspace_name_idx;
UPDATE content_series s
SET workspace_id = w.owner_id
FROM workspaces w
WHERE s.workspace_id = w.id;
WITH dup AS (
    SELECT id,
           row_number() OVER (PARTITION BY workspace_id, lower(name) ORDER BY created_at, id) AS rn
    FROM content_series
)
UPDATE content_series s
SET name = left(s.name, 140) || ' (' || substr(s.id::text, 1, 6) || ')'
FROM dup
WHERE dup.id = s.id AND dup.rn > 1;

-- 3.2 niches: same resolution for duplicate (owner, lower(name)).
DROP INDEX IF EXISTS niches_workspace_name_idx;
UPDATE niches n
SET workspace_id = w.owner_id
FROM workspaces w
WHERE n.workspace_id = w.id;
WITH dup AS (
    SELECT id,
           row_number() OVER (PARTITION BY workspace_id, lower(name) ORDER BY created_at, id) AS rn
    FROM niches
)
UPDATE niches n
SET name = left(n.name, 100) || ' (' || substr(n.id::text, 1, 6) || ')'
FROM dup
WHERE dup.id = n.id AND dup.rn > 1;

-- 3.3 prompt_templates: keep the most recently updated template per (owner, template_key). The
--     per-workspace unique index is still active, so duplicates are removed before the owner is
--     written onto the column.
DELETE FROM prompt_templates t
USING (
    SELECT ranked.id
    FROM (
        SELECT pt.id,
               row_number() OVER (
                   PARTITION BY w.owner_id, pt.template_key
                   ORDER BY pt.updated_at DESC, pt.id) AS rn
        FROM prompt_templates pt
        JOIN workspaces w ON w.id = pt.workspace_id
    ) ranked
    WHERE ranked.rn > 1
) dups
WHERE t.id = dups.id;
UPDATE prompt_templates t
SET workspace_id = w.owner_id
FROM workspaces w
WHERE t.workspace_id = w.id;


-- 3.4 social_accounts: one account per (owner, platform, external_account_id). Publishing jobs of
--     a duplicate account are repointed to the canonical account before the duplicate is removed
--     (the FK would otherwise cascade-delete them).
DROP INDEX IF EXISTS social_accounts_workspace_platform_external_idx;
UPDATE social_accounts a
SET workspace_id = w.owner_id
FROM workspaces w
WHERE a.workspace_id = w.id;
CREATE TEMP TABLE social_account_canonical AS
SELECT id AS canonical_id, workspace_id, platform, external_account_id
FROM (
    SELECT a.id, a.workspace_id, a.platform, a.external_account_id,
           row_number() OVER (
               PARTITION BY a.workspace_id, a.platform, a.external_account_id
               ORDER BY a.updated_at DESC, a.id) AS rn
    FROM social_accounts a
) ranked
WHERE rn = 1;
CREATE TEMP TABLE social_account_dup AS
SELECT a.id AS dup_id, c.canonical_id
FROM social_accounts a
JOIN social_account_canonical c
  ON c.workspace_id = a.workspace_id
 AND c.platform = a.platform
 AND c.external_account_id = a.external_account_id
WHERE a.id <> c.canonical_id;
UPDATE publishing_jobs j
SET social_account_id = d.canonical_id
FROM social_account_dup d
WHERE j.social_account_id = d.dup_id;
DELETE FROM social_accounts a
USING social_account_dup d
WHERE a.id = d.dup_id;
DROP TABLE social_account_dup;
DROP TABLE social_account_canonical;

-- 3.5 billing_accounts: one account per (owner, ledger, currency).
DELETE FROM billing_accounts b
USING (
    SELECT ranked.id
    FROM (
        SELECT a.id,
               row_number() OVER (
                   PARTITION BY w.owner_id, a.ledger, a.currency
                   ORDER BY a.created_at, a.id) AS rn
        FROM billing_accounts a
        JOIN workspaces w ON w.id = a.workspace_id
    ) ranked
    WHERE ranked.rn > 1
) dups
WHERE b.id = dups.id;
UPDATE billing_accounts a
SET workspace_id = w.owner_id
FROM workspaces w
WHERE a.workspace_id = w.id;

-- 3.6 budget_limits: workspace budgets become per-user budgets; credential budgets are replaced
--     by platform budgets in P2 and are removed here. Duplicate workspace budgets of one owner
--     (several workspaces per owner) are collapsed to the most recently updated row first.
DROP INDEX IF EXISTS budget_limits_workspace_idx;
DELETE FROM budget_limits WHERE scope = 'CREDENTIAL';
DELETE FROM budget_limits b
USING (
    SELECT ranked.id
    FROM (
        SELECT bl.id,
               row_number() OVER (
                   PARTITION BY w.owner_id, bl.scope, bl.target_id, bl.period
                   ORDER BY bl.updated_at DESC, bl.id) AS rn
        FROM budget_limits bl
        JOIN workspaces w ON w.id = bl.workspace_id
    ) ranked
    WHERE ranked.rn > 1
) dups
WHERE b.id = dups.id;
UPDATE budget_limits b
SET workspace_id = w.owner_id
FROM workspaces w
WHERE b.workspace_id = w.id;
UPDATE budget_limits SET scope = 'USER' WHERE scope = 'WORKSPACE';


-- 3.7 Remaining per-user tables only need the owner attribution.
UPDATE topics t SET workspace_id = w.owner_id FROM workspaces w WHERE t.workspace_id = w.id;
UPDATE scripts s SET workspace_id = w.owner_id FROM workspaces w WHERE s.workspace_id = w.id;
UPDATE media_assets a SET workspace_id = w.owner_id FROM workspaces w WHERE a.workspace_id = w.id;
UPDATE video_projects p SET workspace_id = w.owner_id FROM workspaces w WHERE p.workspace_id = w.id;
UPDATE video_renders r SET workspace_id = w.owner_id FROM workspaces w WHERE r.workspace_id = w.id;
UPDATE publishing_jobs j SET workspace_id = w.owner_id FROM workspaces w WHERE j.workspace_id = w.id;
UPDATE engagement_snapshots e SET workspace_id = w.owner_id FROM workspaces w WHERE e.workspace_id = w.id;
UPDATE automation_configs c SET workspace_id = w.owner_id FROM workspaces w WHERE c.workspace_id = w.id;
UPDATE automation_runs r SET workspace_id = w.owner_id FROM workspaces w WHERE r.workspace_id = w.id;
UPDATE notifications n SET workspace_id = w.owner_id FROM workspaces w WHERE n.workspace_id = w.id;
UPDATE background_jobs j SET workspace_id = w.owner_id FROM workspaces w WHERE j.workspace_id = w.id;
UPDATE credit_transactions t SET workspace_id = w.owner_id FROM workspaces w WHERE t.workspace_id = w.id;
UPDATE reconciliation_entries r SET workspace_id = w.owner_id FROM workspaces w WHERE r.workspace_id = w.id;
UPDATE generation_usage g SET workspace_id = w.owner_id FROM workspaces w WHERE g.workspace_id = w.id;
UPDATE spend_reservations s SET workspace_id = w.owner_id FROM workspaces w WHERE s.workspace_id = w.id;
UPDATE provider_balance_snapshots b SET workspace_id = w.owner_id FROM workspaces w WHERE b.workspace_id = w.id;
UPDATE audit_logs a SET workspace_id = w.owner_id FROM workspaces w WHERE a.workspace_id = w.id;
UPDATE audit_logs
SET workspace_id = actor_user_id
WHERE workspace_id IS NULL AND actor_user_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------
-- 4. Rename workspace_id to user_id on the per-user tables and re-point the FKs at users(id).
-- ---------------------------------------------------------------------------------------------
DO $$
DECLARE
    t text;
    user_tables CONSTANT text[] := ARRAY[
        'notifications', 'background_jobs', 'content_series', 'topics', 'scripts', 'niches',
        'prompt_templates', 'media_assets', 'video_projects', 'video_renders', 'social_accounts',
        'publishing_jobs', 'engagement_snapshots', 'automation_configs', 'automation_runs',
        'billing_accounts', 'credit_transactions', 'reconciliation_entries', 'generation_usage',
        'spend_reservations', 'provider_balance_snapshots', 'budget_limits'
    ];
BEGIN
    FOREACH t IN ARRAY user_tables LOOP
        EXECUTE format('ALTER TABLE %I RENAME COLUMN workspace_id TO user_id', t);
        EXECUTE format(
            'ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE',
            t, t || '_user_id_fkey');
    END LOOP;
END $$;

-- audit_logs is append-only history: keep user_id without a cascading FK.
ALTER TABLE audit_logs RENAME COLUMN workspace_id TO user_id;

-- oauth_states already carries user_id; the workspace column is redundant.
ALTER TABLE oauth_states DROP COLUMN workspace_id;

-- ---------------------------------------------------------------------------------------------
-- 5. Global provider registry: one provider per code, one model per (provider, external id),
--    one route per task.
-- ---------------------------------------------------------------------------------------------

-- 5.0 Drop the per-workspace uniqueness indexes before rows are merged: re-pointing provider_id
--     can make two rows of the same workspace collide on the old scoped unique index.
DROP INDEX IF EXISTS provider_credentials_workspace_provider_name_idx;
DROP INDEX IF EXISTS provider_models_workspace_provider_external_idx;

-- 5.1 Pick the canonical provider per provider_code (most recently updated wins).
CREATE TEMP TABLE provider_winner AS
SELECT id AS winner_id, provider_code
FROM (
    SELECT p.id, p.provider_code,
           row_number() OVER (
               PARTITION BY p.provider_code
               ORDER BY p.updated_at DESC, p.created_at DESC, p.id) AS rn
    FROM ai_providers p
) ranked
WHERE rn = 1;

CREATE TEMP TABLE provider_remap AS
SELECT p.id AS old_id, w.winner_id
FROM ai_providers p
JOIN provider_winner w ON w.provider_code = p.provider_code
WHERE p.id <> w.winner_id;

UPDATE provider_credentials c set provider_id = m.winner_id
FROM provider_remap m WHERE c.provider_id = m.old_id;
UPDATE provider_models m set provider_id = r.winner_id
FROM provider_remap r WHERE m.provider_id = r.old_id;
UPDATE provider_balance_snapshots b set provider_id = r.winner_id
FROM provider_remap r WHERE b.provider_id = r.old_id;
UPDATE generation_usage g set provider_id = r.winner_id
FROM provider_remap r WHERE g.provider_id = r.old_id;
UPDATE media_assets a set provider_id = r.winner_id
FROM provider_remap r WHERE a.provider_id = r.old_id;
UPDATE spend_reservations s set provider_id = r.winner_id
FROM provider_remap r WHERE s.provider_id = r.old_id;
DELETE FROM ai_providers p USING provider_remap r WHERE p.id = r.old_id;
DROP TABLE provider_remap;

-- 5.2 Pick the canonical model per (provider_id, external_model_id); repoint every reference.
CREATE TEMP TABLE model_winner AS
SELECT id AS winner_id, provider_id, external_model_id
FROM (
    SELECT m.id, m.provider_id, m.external_model_id,
           row_number() OVER (
               PARTITION BY m.provider_id, m.external_model_id
               ORDER BY m.discovered_at, m.id) AS rn
    FROM provider_models m
) ranked
WHERE rn = 1;

CREATE TEMP TABLE model_remap AS
SELECT m.id AS old_id, w.winner_id
FROM provider_models m
JOIN model_winner w
  ON w.provider_id = m.provider_id AND w.external_model_id = m.external_model_id
WHERE m.id <> w.winner_id;

UPDATE task_model_mappings t set model_id = r.winner_id FROM model_remap r WHERE t.model_id = r.old_id;
UPDATE task_model_mappings t set fallback_model_id = r.winner_id FROM model_remap r WHERE t.fallback_model_id = r.old_id;
UPDATE media_assets a set model_id = r.winner_id FROM model_remap r WHERE a.model_id = r.old_id;
UPDATE generation_usage g set model_id = r.winner_id FROM model_remap r WHERE g.model_id = r.old_id;
UPDATE spend_reservations s set model_id = r.winner_id FROM model_remap r WHERE s.model_id = r.old_id;
DELETE FROM provider_models m USING model_remap r WHERE m.id = r.old_id;
DROP TABLE model_remap;
DROP TABLE model_winner;

-- 5.3 One routing row per task (most recent row with a model wins).
WITH ranked AS (
    SELECT ctid,
           row_number() OVER (
               PARTITION BY task ORDER BY (model_id IS NOT NULL) DESC, updated_at DESC, ctid) AS rn
    FROM task_model_mappings
)
DELETE FROM task_model_mappings t
USING ranked r
WHERE t.ctid = r.ctid AND r.rn > 1;

ALTER TABLE task_model_mappings DROP CONSTRAINT task_model_mappings_pkey;
ALTER TABLE task_model_mappings DROP COLUMN workspace_id;
ALTER TABLE task_model_mappings ADD PRIMARY KEY (task);

-- 5.4 Provider rows become global.
DROP INDEX IF EXISTS ai_providers_workspace_code_idx;
DROP INDEX IF EXISTS ai_providers_workspace_idx;
ALTER TABLE ai_providers DROP COLUMN workspace_id;
CREATE UNIQUE INDEX ai_providers_global_code_idx ON ai_providers (provider_code);

DROP INDEX IF EXISTS provider_models_workspace_provider_external_idx;
DROP INDEX IF EXISTS provider_models_workspace_idx;
DROP INDEX IF EXISTS provider_models_workspace_provider_idx;
ALTER TABLE provider_models DROP COLUMN workspace_id;
CREATE UNIQUE INDEX provider_models_global_provider_external_idx
    ON provider_models (provider_id, external_model_id);

-- 5.5 Credentials: keep the most recently validated credential per provider enabled and disable
--     the rest (no secret deleted). Resolve duplicate names, then drop the workspace column.
DROP INDEX IF EXISTS provider_credentials_workspace_idx;
DROP INDEX IF EXISTS provider_credentials_workspace_provider_idx;
DROP INDEX IF EXISTS provider_credentials_workspace_provider_name_idx;

WITH ranked AS (
    SELECT id,
           row_number() OVER (
               PARTITION BY provider_id
               ORDER BY (validation_status = 'VALID') DESC,
                        last_validated_at DESC NULLS LAST,
                        updated_at DESC,
                        id) AS rn
    FROM provider_credentials
)
UPDATE provider_credentials c
SET enabled = (ranked.rn = 1)
FROM ranked
WHERE c.id = ranked.id;

WITH dup AS (
    SELECT id,
           row_number() OVER (
               PARTITION BY provider_id, lower(credential_name)
               ORDER BY updated_at DESC, id) AS rn
    FROM provider_credentials
)
UPDATE provider_credentials c
SET credential_name = left(c.credential_name, 100) || ' ' || substr(c.id::text, 1, 8)
FROM dup
WHERE c.id = dup.id AND dup.rn > 1;

ALTER TABLE provider_credentials DROP COLUMN workspace_id;
CREATE INDEX provider_credentials_provider_idx ON provider_credentials (provider_id);
CREATE UNIQUE INDEX provider_credentials_global_provider_name_idx
    ON provider_credentials (provider_id, lower(credential_name));

-- ---------------------------------------------------------------------------------------------
-- 6. Media delivery becomes a single platform configuration.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE media_delivery_config_new (
    singleton                BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    mode                     VARCHAR(32) NOT NULL DEFAULT 'TEMPORARY_SIGNED_HOSTING',
    public_base_url          TEXT,
    signed_url_ttl_seconds   INT NOT NULL DEFAULT 900,
    reachability_verified_at TIMESTAMPTZ,
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO media_delivery_config_new (singleton) VALUES (TRUE);
UPDATE media_delivery_config_new n
SET mode = d.mode,
    public_base_url = d.public_base_url,
    signed_url_ttl_seconds = d.signed_url_ttl_seconds,
    reachability_verified_at = d.reachability_verified_at,
    updated_at = d.updated_at
FROM (
    SELECT * FROM media_delivery_config ORDER BY updated_at DESC LIMIT 1
) d
WHERE n.singleton;
DROP TABLE media_delivery_config;
ALTER TABLE media_delivery_config_new RENAME TO media_delivery_config;

-- ---------------------------------------------------------------------------------------------
-- 7. Content series: drop the project scope and add the series/one-time discriminator.
-- ---------------------------------------------------------------------------------------------
DROP INDEX IF EXISTS content_series_project_idx;
ALTER TABLE content_series DROP COLUMN project_id;
ALTER TABLE content_series
    ADD COLUMN mode VARCHAR(16) NOT NULL DEFAULT 'SERIES'
        CHECK (mode IN ('SERIES', 'ONE_TIME'));
CREATE UNIQUE INDEX content_series_user_name_idx ON content_series (user_id, lower(name));
CREATE INDEX content_series_user_mode_created_idx
    ON content_series (user_id, mode, created_at DESC, id);

DROP INDEX IF EXISTS niches_workspace_idx;
CREATE UNIQUE INDEX niches_user_name_idx ON niches (user_id, lower(name));
CREATE INDEX niches_user_idx ON niches (user_id);

DROP INDEX IF EXISTS prompt_templates_workspace_key_idx;
DROP INDEX IF EXISTS prompt_templates_workspace_idx;
CREATE UNIQUE INDEX prompt_templates_user_key_idx ON prompt_templates (user_id, template_key);
CREATE INDEX prompt_templates_user_idx ON prompt_templates (user_id);

DROP INDEX IF EXISTS social_accounts_workspace_idx;
CREATE UNIQUE INDEX social_accounts_user_platform_external_idx
    ON social_accounts (user_id, platform, external_account_id);
CREATE INDEX social_accounts_user_idx ON social_accounts (user_id, platform);

-- ---------------------------------------------------------------------------------------------
-- 8. Drop the workspace/project tables and the V015/V009 migration helpers.
-- ---------------------------------------------------------------------------------------------
DROP TABLE IF EXISTS projects;
DROP TABLE IF EXISTS workspace_members;
DROP TABLE IF EXISTS workspaces;
DROP TABLE IF EXISTS provider_catalog_removals;
DROP TABLE IF EXISTS provider_clone_plan;
DROP TABLE IF EXISTS model_clone_plan;

-- ---------------------------------------------------------------------------------------------
-- 9. Indexes for the admin usage dashboard and the video library read model.
-- ---------------------------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS generation_usage_created_idx
    ON generation_usage (created_at DESC);
CREATE INDEX IF NOT EXISTS generation_usage_provider_task_created_idx
    ON generation_usage (provider_id, task, created_at DESC);
CREATE INDEX IF NOT EXISTS video_projects_created_idx
    ON video_projects (created_at DESC);
CREATE INDEX IF NOT EXISTS video_projects_user_created_idx
    ON video_projects (user_id, created_at DESC, id);
CREATE INDEX IF NOT EXISTS publishing_jobs_published_idx
    ON publishing_jobs (published_at DESC) WHERE status = 'PUBLISHED';
CREATE INDEX IF NOT EXISTS publishing_jobs_video_idx
    ON publishing_jobs (video_project_id, user_id);





