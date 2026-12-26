-- V007: remembers provider codes a workspace admin explicitly removed from the provider catalog so
-- the startup catalog seeding does not recreate them. Re-registering a provider clears the tombstone.

CREATE TABLE provider_catalog_removals (
    provider_code VARCHAR(64) PRIMARY KEY,
    removed_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
