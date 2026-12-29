CREATE TABLE harness_thread (
  id uuid PRIMARY KEY,
  owner_key uuid NOT NULL,
  app text NOT NULL,
  revision bigint NOT NULL DEFAULT 0,
  memory jsonb NOT NULL DEFAULT '{}',
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX harness_owner_recent ON harness_thread(owner_key, app, updated_at DESC);
CREATE INDEX harness_expiry ON harness_thread(updated_at);

-- Keep a small idempotency receipt after deletion, never the conversation payload.
CREATE TABLE harness_run (
  run_id uuid PRIMARY KEY,
  owner_key uuid NOT NULL,
  app text NOT NULL,
  turn_id uuid NOT NULL,
  thread_id uuid REFERENCES harness_thread ON DELETE SET NULL,
  request_hash text NOT NULL,
  trace_id text NOT NULL,
  state text NOT NULL CHECK (state IN ('RUNNING','COMPLETED','CANCELLED','INTERRUPTED','FAILED')),
  revision bigint,
  payload jsonb,
  started_at timestamptz NOT NULL DEFAULT now(),
  deadline timestamptz NOT NULL,
  finished_at timestamptz,
  UNIQUE(owner_key, app, turn_id),
  UNIQUE(thread_id, revision)
);
CREATE UNIQUE INDEX harness_one_active ON harness_run(thread_id) WHERE state='RUNNING';
CREATE INDEX harness_deadline ON harness_run(deadline) WHERE state='RUNNING';
CREATE INDEX harness_receipt_expiry ON harness_run(started_at);
