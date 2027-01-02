ALTER TABLE publishing_jobs ADD COLUMN upload_outcome VARCHAR(24)
    CHECK (upload_outcome IN ('PRE_UPLOAD', 'UPLOAD_STARTED', 'NOT_PUBLISHED'));
