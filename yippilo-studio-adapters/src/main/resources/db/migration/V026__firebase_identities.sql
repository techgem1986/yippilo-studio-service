CREATE TABLE firebase_identities (
    user_id UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    firebase_uid VARCHAR(128) NOT NULL UNIQUE
);
