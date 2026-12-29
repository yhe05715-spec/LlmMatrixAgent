window.learningSchema = [
  {
    "keys": [
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (tenant_key, code)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (tenant_key, id)"
      }
    ],
    "name": "ai_application",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "tenant_key",
        "type": "text",
        "notNull": true
      },
      {
        "name": "code",
        "type": "text",
        "notNull": true
      },
      {
        "name": "name",
        "type": "text",
        "notNull": true
      },
      {
        "name": "enabled",
        "type": "boolean",
        "notNull": true
      },
      {
        "name": "revision",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "updated_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": []
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (tenant_key, application_id) REFERENCES ai_application(tenant_key, id)"
      },
      {
        "type": "f",
        "definition": "FOREIGN KEY (tenant_key, base_id) REFERENCES knowledge_base(tenant_key, id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (tenant_key, application_id, base_id)"
      }
    ],
    "name": "application_knowledge_base",
    "columns": [
      {
        "name": "tenant_key",
        "type": "text",
        "notNull": true
      },
      {
        "name": "application_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "base_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "ai_application",
      "knowledge_base"
    ]
  },
  {
    "keys": [
      {
        "type": "p",
        "definition": "PRIMARY KEY (installed_rank)"
      }
    ],
    "name": "flyway_schema_history",
    "columns": [
      {
        "name": "installed_rank",
        "type": "integer",
        "notNull": true
      },
      {
        "name": "version",
        "type": "character varying(50)",
        "notNull": false
      },
      {
        "name": "description",
        "type": "character varying(200)",
        "notNull": true
      },
      {
        "name": "type",
        "type": "character varying(20)",
        "notNull": true
      },
      {
        "name": "script",
        "type": "character varying(1000)",
        "notNull": true
      },
      {
        "name": "checksum",
        "type": "integer",
        "notNull": false
      },
      {
        "name": "installed_by",
        "type": "character varying(100)",
        "notNull": true
      },
      {
        "name": "installed_on",
        "type": "timestamp without time zone",
        "notNull": true
      },
      {
        "name": "execution_time",
        "type": "integer",
        "notNull": true
      },
      {
        "name": "success",
        "type": "boolean",
        "notNull": true
      }
    ],
    "references": []
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (thread_id) REFERENCES harness_thread(id) ON DELETE SET NULL"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (run_id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (owner_key, app, turn_id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (thread_id, revision)"
      }
    ],
    "name": "harness_run",
    "columns": [
      {
        "name": "run_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "owner_key",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "app",
        "type": "text",
        "notNull": true
      },
      {
        "name": "turn_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "thread_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "request_hash",
        "type": "text",
        "notNull": true
      },
      {
        "name": "trace_id",
        "type": "text",
        "notNull": true
      },
      {
        "name": "state",
        "type": "text",
        "notNull": true
      },
      {
        "name": "revision",
        "type": "bigint",
        "notNull": false
      },
      {
        "name": "payload",
        "type": "jsonb",
        "notNull": false
      },
      {
        "name": "started_at",
        "type": "timestamp with time zone",
        "notNull": true
      },
      {
        "name": "deadline",
        "type": "timestamp with time zone",
        "notNull": true
      },
      {
        "name": "finished_at",
        "type": "timestamp with time zone",
        "notNull": false
      }
    ],
    "references": [
      "harness_thread"
    ]
  },
  {
    "keys": [
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      }
    ],
    "name": "harness_thread",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "owner_key",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "app",
        "type": "text",
        "notNull": true
      },
      {
        "name": "revision",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "memory",
        "type": "jsonb",
        "notNull": true
      },
      {
        "name": "updated_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": []
  },
  {
    "keys": [
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (tenant_key, code)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (tenant_key, id)"
      }
    ],
    "name": "knowledge_base",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "tenant_key",
        "type": "text",
        "notNull": true
      },
      {
        "name": "code",
        "type": "text",
        "notNull": true
      },
      {
        "name": "visibility",
        "type": "text",
        "notNull": true
      },
      {
        "name": "embedding_profile",
        "type": "jsonb",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      },
      {
        "name": "name",
        "type": "text",
        "notNull": true
      },
      {
        "name": "description",
        "type": "text",
        "notNull": true
      },
      {
        "name": "status",
        "type": "text",
        "notNull": true
      },
      {
        "name": "revision",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "updated_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": []
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (version_id) REFERENCES knowledge_document_version(id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (version_id, ordinal)"
      }
    ],
    "name": "knowledge_chunk",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "version_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "ordinal",
        "type": "integer",
        "notNull": true
      },
      {
        "name": "title_path",
        "type": "text",
        "notNull": true
      },
      {
        "name": "source_span",
        "type": "jsonb",
        "notNull": true
      },
      {
        "name": "content",
        "type": "text",
        "notNull": true
      },
      {
        "name": "embedding_text",
        "type": "text",
        "notNull": true
      },
      {
        "name": "identifiers",
        "type": "text[]",
        "notNull": true
      },
      {
        "name": "embedding",
        "type": "vector(1024)",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "knowledge_document_version"
    ]
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (id, active_version_id) REFERENCES knowledge_document_version(document_id, id)"
      },
      {
        "type": "f",
        "definition": "FOREIGN KEY (base_id) REFERENCES knowledge_base(id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (base_id, canonical_url, platform, applies_to)"
      }
    ],
    "name": "knowledge_document",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "base_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "canonical_url",
        "type": "text",
        "notNull": true
      },
      {
        "name": "platform",
        "type": "text",
        "notNull": true
      },
      {
        "name": "applies_to",
        "type": "text",
        "notNull": true
      },
      {
        "name": "revision",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "active_version_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "offline_at",
        "type": "timestamp with time zone",
        "notNull": false
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "knowledge_base",
      "knowledge_document_version"
    ]
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (document_id) REFERENCES knowledge_document(id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (document_id, id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (document_id, version_no)"
      }
    ],
    "name": "knowledge_document_version",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "document_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "version_no",
        "type": "integer",
        "notNull": true
      },
      {
        "name": "title",
        "type": "character varying(255)",
        "notNull": true
      },
      {
        "name": "raw_content",
        "type": "text",
        "notNull": true
      },
      {
        "name": "fingerprint",
        "type": "text",
        "notNull": true
      },
      {
        "name": "profile",
        "type": "jsonb",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "knowledge_document"
    ]
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (version_id) REFERENCES knowledge_document_version(id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      },
      {
        "type": "u",
        "definition": "UNIQUE (version_id, attempt)"
      }
    ],
    "name": "knowledge_ingestion_job",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "version_id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "attempt",
        "type": "integer",
        "notNull": true
      },
      {
        "name": "expected_revision",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "status",
        "type": "text",
        "notNull": true
      },
      {
        "name": "error_code",
        "type": "text",
        "notNull": false
      },
      {
        "name": "updated_at",
        "type": "timestamp with time zone",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "knowledge_document_version"
    ]
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (job_id) REFERENCES knowledge_ingestion_job(id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      }
    ],
    "name": "model_call_log",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "trace_id",
        "type": "text",
        "notNull": true
      },
      {
        "name": "request_id",
        "type": "text",
        "notNull": true
      },
      {
        "name": "job_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "app",
        "type": "text",
        "notNull": true
      },
      {
        "name": "purpose",
        "type": "text",
        "notNull": true
      },
      {
        "name": "model",
        "type": "text",
        "notNull": true
      },
      {
        "name": "status",
        "type": "text",
        "notNull": true
      },
      {
        "name": "latency_ms",
        "type": "bigint",
        "notNull": true
      },
      {
        "name": "input_tokens",
        "type": "integer",
        "notNull": false
      },
      {
        "name": "output_tokens",
        "type": "integer",
        "notNull": false
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      }
    ],
    "references": [
      "knowledge_ingestion_job"
    ]
  },
  {
    "keys": [
      {
        "type": "f",
        "definition": "FOREIGN KEY (application_id) REFERENCES ai_application(id)"
      },
      {
        "type": "f",
        "definition": "FOREIGN KEY (base_id) REFERENCES knowledge_base(id)"
      },
      {
        "type": "f",
        "definition": "FOREIGN KEY (document_id) REFERENCES knowledge_document(id)"
      },
      {
        "type": "f",
        "definition": "FOREIGN KEY (document_id, version_id) REFERENCES knowledge_document_version(document_id, id)"
      },
      {
        "type": "p",
        "definition": "PRIMARY KEY (id)"
      }
    ],
    "name": "operation_audit_log",
    "columns": [
      {
        "name": "id",
        "type": "uuid",
        "notNull": true
      },
      {
        "name": "document_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "version_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "request_id",
        "type": "text",
        "notNull": true
      },
      {
        "name": "action",
        "type": "text",
        "notNull": true
      },
      {
        "name": "entrypoint",
        "type": "text",
        "notNull": true
      },
      {
        "name": "result",
        "type": "text",
        "notNull": true
      },
      {
        "name": "created_at",
        "type": "timestamp with time zone",
        "notNull": true
      },
      {
        "name": "base_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "application_id",
        "type": "uuid",
        "notNull": false
      },
      {
        "name": "details",
        "type": "jsonb",
        "notNull": true
      }
    ],
    "references": [
      "ai_application",
      "knowledge_base",
      "knowledge_document",
      "knowledge_document_version"
    ]
  }
];