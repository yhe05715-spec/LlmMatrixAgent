-- Run in the local test database. The fixture is rolled back.
BEGIN;
DO $$
DECLARE
    selected_version uuid;
    new_job uuid := gen_random_uuid();
    next_attempt integer;
    expected bigint;
    recorded text[];
BEGIN
    SELECT v.id,d.revision INTO STRICT selected_version,expected
    FROM matrix.knowledge_document_version v JOIN matrix.knowledge_document d ON d.id=v.document_id
    WHERE NOT EXISTS (
        SELECT 1 FROM matrix.knowledge_ingestion_job j
        WHERE j.version_id=v.id AND j.status IN ('PENDING','PARSING','EMBEDDING','PUBLISHING')
    ) LIMIT 1;
    SELECT coalesce(max(attempt),0)+1 INTO next_attempt
    FROM matrix.knowledge_ingestion_job WHERE version_id=selected_version;
    INSERT INTO matrix.knowledge_ingestion_job(id,version_id,attempt,expected_revision)
        VALUES (new_job,selected_version,next_attempt,expected);
    UPDATE matrix.knowledge_ingestion_job SET status='PARSING' WHERE id=new_job;
    UPDATE matrix.knowledge_ingestion_job SET status='EMBEDDING' WHERE id=new_job;
    UPDATE matrix.knowledge_ingestion_job SET status='EMBEDDING' WHERE id=new_job;
    UPDATE matrix.knowledge_ingestion_job SET status='FAILED',error_code='TEST_ROLLBACK' WHERE id=new_job;
    SELECT array_agg(status ORDER BY id) INTO recorded FROM matrix.knowledge_ingestion_stage WHERE job_id=new_job;
    IF recorded IS DISTINCT FROM ARRAY['PENDING','PARSING','EMBEDDING','FAILED'] THEN
        RAISE EXCEPTION 'Unexpected stages: %', recorded;
    END IF;
END;
$$;
ROLLBACK;
