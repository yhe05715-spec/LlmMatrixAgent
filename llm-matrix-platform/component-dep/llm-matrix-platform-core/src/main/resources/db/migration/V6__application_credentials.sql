CREATE TABLE application_credential (
    id uuid PRIMARY KEY,
    application_id uuid NOT NULL REFERENCES ai_application(id),
    label text NOT NULL CHECK (length(btrim(label)) BETWEEN 1 AND 80),
    secret_digest bytea NOT NULL CHECK (octet_length(secret_digest) = 32),
    created_at timestamptz NOT NULL DEFAULT now(),
    revoked_at timestamptz
);
CREATE INDEX application_credential_application_idx ON application_credential(application_id, created_at DESC, id);
