-- Existing sessions use mutable email addresses as principal names. Invalidate them once so
-- subsequent sessions are indexed by immutable user ID and can always be revoked.
DELETE FROM spring_session WHERE principal_name IS NOT NULL;
