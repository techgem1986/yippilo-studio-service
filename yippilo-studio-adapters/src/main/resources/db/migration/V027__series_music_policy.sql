-- Existing series retain their provider-generated music fallback. Newly created series explicitly
-- disable it so skipping the optional music step does not trigger a paid provider call.
ALTER TABLE content_series
    ADD COLUMN generate_music_when_no_preset BOOLEAN NOT NULL DEFAULT TRUE;
