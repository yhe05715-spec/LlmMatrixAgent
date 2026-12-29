CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE knowledge_base (
    id uuid PRIMARY KEY,
    tenant_key text NOT NULL,
    code text NOT NULL,
    visibility text NOT NULL DEFAULT 'PUBLIC',
    embedding_profile jsonb NOT NULL CHECK (jsonb_typeof(embedding_profile) = 'object'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_key, code)
);

CREATE TABLE knowledge_document (
    id uuid PRIMARY KEY,
    base_id uuid NOT NULL REFERENCES knowledge_base(id),
    canonical_url text NOT NULL,
    platform text NOT NULL DEFAULT 'ALL',
    applies_to text NOT NULL DEFAULT 'ALL',
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    active_version_id uuid,
    offline_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (base_id, canonical_url, platform, applies_to),
    CHECK (offline_at IS NULL OR active_version_id IS NULL)
);

CREATE TABLE knowledge_document_version (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES knowledge_document(id),
    version_no integer NOT NULL CHECK (version_no > 0),
    title varchar(255) NOT NULL,
    raw_content text NOT NULL,
    fingerprint text NOT NULL,
    profile jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (document_id, version_no),
    UNIQUE (document_id, id)
);

ALTER TABLE knowledge_document ADD CONSTRAINT active_version_owned_by_document
    FOREIGN KEY (id, active_version_id) REFERENCES knowledge_document_version(document_id, id);

CREATE TABLE knowledge_chunk (
    id uuid PRIMARY KEY,
    version_id uuid NOT NULL REFERENCES knowledge_document_version(id),
    ordinal integer NOT NULL CHECK (ordinal >= 0),
    title_path text NOT NULL,
    source_span jsonb NOT NULL,
    content text NOT NULL,
    embedding_text text NOT NULL,
    identifiers text[] NOT NULL DEFAULT '{}',
    embedding vector(1024) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (version_id, ordinal)
);
CREATE INDEX knowledge_chunk_identifiers_idx ON knowledge_chunk USING gin (identifiers);

CREATE TABLE knowledge_ingestion_job (
    id uuid PRIMARY KEY,
    version_id uuid NOT NULL REFERENCES knowledge_document_version(id),
    attempt integer NOT NULL DEFAULT 1 CHECK (attempt > 0),
    expected_revision bigint NOT NULL CHECK (expected_revision > 0),
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN (
        'PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING', 'SUCCEEDED', 'FAILED', 'SUPERSEDED'
    )),
    error_code text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (version_id, attempt)
);
CREATE UNIQUE INDEX knowledge_ingestion_job_live_version_idx
    ON knowledge_ingestion_job (version_id)
    WHERE status IN ('PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING');
CREATE INDEX knowledge_ingestion_job_queue_idx ON knowledge_ingestion_job (status, created_at, id);

CREATE TABLE model_call_log (
    id uuid PRIMARY KEY,
    trace_id text NOT NULL,
    request_id text NOT NULL,
    job_id uuid REFERENCES knowledge_ingestion_job(id),
    app text NOT NULL,
    purpose text NOT NULL,
    model text NOT NULL,
    status text NOT NULL CHECK (status IN ('SUCCESS', 'FAILED', 'TIMEOUT')),
    latency_ms bigint NOT NULL CHECK (latency_ms >= 0),
    input_tokens integer CHECK (input_tokens >= 0),
    output_tokens integer CHECK (output_tokens >= 0),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX model_call_trace_idx ON model_call_log (trace_id, created_at);
CREATE INDEX model_call_job_idx ON model_call_log (job_id);
CREATE INDEX model_call_created_idx ON model_call_log (created_at);

CREATE TABLE operation_audit_log (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL REFERENCES knowledge_document(id),
    version_id uuid,
    request_id text NOT NULL,
    action text NOT NULL,
    entrypoint text NOT NULL,
    result text NOT NULL CHECK (result IN ('SUCCESS', 'FAILED', 'REJECTED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (document_id, version_id) REFERENCES knowledge_document_version(document_id, id)
);
CREATE INDEX operation_audit_document_idx ON operation_audit_log (document_id, created_at);
CREATE INDEX operation_audit_created_idx ON operation_audit_log (created_at);

INSERT INTO knowledge_base (id, tenant_key, code, embedding_profile)
VALUES ('11111111-1111-4111-8111-111111111111', 'local', 'jpush-public', '{}'::jsonb);
