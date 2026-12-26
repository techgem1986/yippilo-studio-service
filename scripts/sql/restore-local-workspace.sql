-- Restore the bootstrap "Local Workspace" that the Phase-4 E2E test had renamed at runtime (it is
-- created once at bootstrap when no users exist, so it is not re-created on restart). Only inserted
-- when the admin has no workspace named Local Workspace, so this is a no-op on fresh installs.
INSERT INTO workspaces (id, name, workspace_type, owner_id, timezone, currency, created_at)
SELECT
    'ee473f32-983a-477c-ab3f-c5e192d0340e',
    'Local Workspace',
    'LOCAL',
    u.id,
    'UTC',
    'USD',
    now()
FROM users u
WHERE u.email = 'admin@yippilo.local'
  AND NOT EXISTS (SELECT 1 FROM workspaces w WHERE lower(w.name) = 'local workspace')
ON CONFLICT (id) DO NOTHING;

INSERT INTO workspace_members (workspace_id, user_id, role, status, created_at)
SELECT w.id, u.id, 'ADMIN', 'ACTIVE', now()
FROM workspaces w
JOIN users u ON u.email = 'admin@yippilo.local'
WHERE w.id = 'ee473f32-983a-477c-ab3f-c5e192d0340e'
ON CONFLICT DO NOTHING;

INSERT INTO projects (id, workspace_id, name, created_at)
SELECT gen_random_uuid(), 'ee473f32-983a-477c-ab3f-c5e192d0340e', 'Core', now()
WHERE EXISTS (SELECT 1 FROM workspaces WHERE id = 'ee473f32-983a-477c-ab3f-c5e192d0340e')
  AND NOT EXISTS (
    SELECT 1 FROM projects WHERE workspace_id = 'ee473f32-983a-477c-ab3f-c5e192d0340e')
ON CONFLICT DO NOTHING;

