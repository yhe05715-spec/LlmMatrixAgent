ALTER TABLE knowledge_base
    ADD COLUMN name text,
    ADD COLUMN description text NOT NULL DEFAULT '' CHECK (length(description) <= 500),
    ADD COLUMN status text NOT NULL DEFAULT 'ENABLED' CHECK (status IN ('ENABLED','DISABLED','ARCHIVED')),
    ADD COLUMN revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD UNIQUE (tenant_key, id);

UPDATE knowledge_base SET name = CASE WHEN code='jpush-public' THEN '极光推送'
    ELSE left(code,80) END;
ALTER TABLE knowledge_base ALTER COLUMN name SET NOT NULL,
    ADD CHECK (length(btrim(name)) BETWEEN 1 AND 80);

CREATE TABLE ai_application (
    id uuid PRIMARY KEY,
    tenant_key text NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_key, code),
    UNIQUE (tenant_key, id)
);

CREATE TABLE application_knowledge_base (
    tenant_key text NOT NULL,
    application_id uuid NOT NULL,
    base_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_key, application_id, base_id),
    FOREIGN KEY (tenant_key, application_id) REFERENCES ai_application(tenant_key,id),
    FOREIGN KEY (tenant_key, base_id) REFERENCES knowledge_base(tenant_key,id)
);
CREATE INDEX application_base_reverse_idx ON application_knowledge_base(tenant_key,base_id,application_id);

INSERT INTO ai_application (id,tenant_key,code,name) VALUES
    (gen_random_uuid(),'local','jpush-support','极光推送客服'),
    (gen_random_uuid(),'local','engagelab-ma','EngageLab MA 客服');
INSERT INTO application_knowledge_base (tenant_key,application_id,base_id)
SELECT a.tenant_key,a.id,b.id FROM ai_application a JOIN knowledge_base b USING (tenant_key)
WHERE a.tenant_key='local' AND a.code='jpush-support' AND b.code='jpush-public' AND b.visibility='PUBLIC';

ALTER TABLE operation_audit_log
    ALTER COLUMN document_id DROP NOT NULL,
    ADD COLUMN base_id uuid REFERENCES knowledge_base(id),
    ADD COLUMN application_id uuid REFERENCES ai_application(id),
    ADD COLUMN details jsonb NOT NULL DEFAULT '{}',
    ADD CHECK (num_nonnulls(document_id,base_id,application_id)=1),
    ADD CHECK (version_id IS NULL OR document_id IS NOT NULL);
