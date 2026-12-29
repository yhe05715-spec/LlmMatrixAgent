CREATE TABLE knowledge_ingestion_stage (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job_id uuid NOT NULL REFERENCES knowledge_ingestion_job(id) ON DELETE CASCADE,
    status text NOT NULL CHECK (status IN (
        'PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING', 'SUCCEEDED', 'FAILED', 'SUPERSEDED'
    )),
    error_code text,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX knowledge_ingestion_stage_job_idx ON knowledge_ingestion_stage(job_id, id);

CREATE FUNCTION capture_knowledge_ingestion_stage() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        INSERT INTO knowledge_ingestion_stage(job_id, status, error_code)
        VALUES (NEW.id, NEW.status, NEW.error_code);
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        INSERT INTO knowledge_ingestion_stage(job_id, status, error_code)
        VALUES (NEW.id, NEW.status, NEW.error_code);
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER knowledge_ingestion_stage_history
AFTER INSERT OR UPDATE OF status ON knowledge_ingestion_job
FOR EACH ROW EXECUTE FUNCTION capture_knowledge_ingestion_stage();
