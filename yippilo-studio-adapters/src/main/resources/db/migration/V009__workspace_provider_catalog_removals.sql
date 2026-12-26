-- Provider catalog removals are workspace-scoped. A removal in one workspace must not hide a
-- provider from another workspace.
ALTER TABLE provider_catalog_removals ADD COLUMN IF NOT EXISTS workspace_id UUID;

-- Existing globally-scoped tombstones predate workspace scoping and cannot be attributed safely.
-- Remove them rather than hiding providers from every workspace.
DELETE FROM provider_catalog_removals WHERE workspace_id IS NULL;

ALTER TABLE provider_catalog_removals ALTER COLUMN workspace_id SET NOT NULL;

ALTER TABLE provider_catalog_removals
    DROP CONSTRAINT IF EXISTS provider_catalog_removals_pkey;

ALTER TABLE provider_catalog_removals
    ADD CONSTRAINT provider_catalog_removals_pkey
    PRIMARY KEY (workspace_id, provider_code);

ALTER TABLE provider_catalog_removals
    ADD CONSTRAINT provider_catalog_removals_workspace_fk
    FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE;
