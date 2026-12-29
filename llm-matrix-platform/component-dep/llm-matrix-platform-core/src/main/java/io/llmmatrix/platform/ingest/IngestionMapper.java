package io.llmmatrix.platform.ingest;

import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IngestionMapper {
    String LOCAL_PUBLIC = "tenant_key = 'local' AND visibility = 'PUBLIC'";
    String BASE = """
            SELECT id::text AS base_id, status FROM knowledge_base WHERE
            """ + LOCAL_PUBLIC + """
             AND CASE WHEN CAST(#{baseId} AS uuid) IS NULL THEN code = 'jpush-public'
                      ELSE id = CAST(#{baseId} AS uuid) END
            """;
    @Select(BASE)
    BaseRow base(@Param("baseId") String baseId);

    @Select(BASE + " FOR SHARE")
    BaseRow lockBase(@Param("baseId") String baseId);

    @Select(BASE + " FOR UPDATE")
    BaseRow lockPublicationBase(@Param("baseId") String baseId);

    String DOCUMENT_SUMMARY = """
            SELECT d.id::text AS document_id, COALESCE(active.title, latest.title) AS title, d.canonical_url AS source_url, d.platform, d.applies_to,
                   d.active_version_id::text AS active_version_id, d.offline_at IS NOT NULL AS offline,
                   latest.job_id, latest.version_id, latest.status, latest.error_code, d.base_id::text AS base_id
              FROM knowledge_document d
              LEFT JOIN knowledge_document_version active ON active.id = d.active_version_id
              JOIN LATERAL (
                  SELECT v.title, j.id::text AS job_id, v.id::text AS version_id, j.status, j.error_code
                    FROM knowledge_document_version v JOIN knowledge_ingestion_job j ON j.version_id = v.id
                   WHERE v.document_id = d.id
                   ORDER BY v.version_no DESC, j.attempt DESC LIMIT 1
              ) latest ON TRUE
             WHERE d.base_id = CAST(#{baseId} AS uuid)
            """;

    @Insert("""
            INSERT INTO knowledge_document (id, base_id, canonical_url, platform, applies_to)
            VALUES (CAST(#{id} AS uuid), CAST(#{baseId} AS uuid), #{sourceUrl}, #{platform}, #{appliesTo})
            ON CONFLICT (base_id, canonical_url, platform, applies_to) DO NOTHING
            """)
    int insertDocument(@Param("id") String id, @Param("baseId") String baseId, @Param("sourceUrl") String sourceUrl,
                       @Param("platform") String platform, @Param("appliesTo") String appliesTo);

    @Select("""
            SELECT d.id::text AS document_id, d.revision, d.active_version_id::text AS active_version_id, d.offline_at IS NOT NULL AS offline
              FROM knowledge_document d
             WHERE d.base_id = CAST(#{baseId} AS uuid)
               AND d.canonical_url = #{sourceUrl} AND d.platform = #{platform} AND d.applies_to = #{appliesTo}
               FOR UPDATE
            """)
    DocumentLock lockByKey(@Param("baseId") String baseId, @Param("sourceUrl") String sourceUrl,
                           @Param("platform") String platform, @Param("appliesTo") String appliesTo);

    @Select("""
            SELECT d.id::text AS document_id, d.revision, d.active_version_id::text AS active_version_id, d.offline_at IS NOT NULL AS offline
              FROM knowledge_document d
             WHERE d.base_id = CAST(#{baseId} AS uuid) AND d.id = CAST(#{id} AS uuid)
               FOR UPDATE
            """)
    DocumentLock lockById(@Param("baseId") String baseId, @Param("id") String id);

    @Select("""
            SELECT j.id::text AS job_id, v.id::text AS version_id, v.version_no, j.attempt, j.expected_revision,
                   j.status, j.error_code, v.fingerprint, v.profile ->> 'processing' AS processing
              FROM knowledge_document_version v JOIN knowledge_ingestion_job j ON j.version_id = v.id
             WHERE v.document_id = CAST(#{documentId} AS uuid)
             ORDER BY v.version_no DESC, j.attempt DESC LIMIT 1
            """)
    Target latest(@Param("documentId") String documentId);

    @Select("""
            SELECT j.id::text AS job_id, v.id::text AS version_id, v.version_no, j.attempt, j.expected_revision,
                   j.status, j.error_code, v.fingerprint, v.profile ->> 'processing' AS processing
              FROM knowledge_ingestion_job j JOIN knowledge_document_version v ON v.id = j.version_id
             WHERE v.id = CAST(#{versionId} AS uuid) AND j.attempt > #{attempt}
             ORDER BY j.attempt LIMIT 1
            """)
    Target successor(@Param("versionId") String versionId, @Param("attempt") int attempt);

    @Update("""
            UPDATE knowledge_document SET revision = revision + 1 WHERE id = CAST(#{documentId} AS uuid)
            """)
    int bumpRevision(@Param("documentId") String documentId);

    @Insert("""
            INSERT INTO knowledge_document_version
                (id, document_id, version_no, title, raw_content, fingerprint, profile)
            VALUES (CAST(#{id} AS uuid), CAST(#{documentId} AS uuid), #{number}, #{title}, #{rawContent},
                    #{fingerprint}, jsonb_build_object('processing', CAST(#{processing} AS text), 'dimensions', 1024,
                                                      'digest', (
                            SELECT b.embedding_profile ->> 'digest' FROM knowledge_base b
                              JOIN knowledge_document d ON d.base_id = b.id
                             WHERE d.id = CAST(#{documentId} AS uuid))))
            """)
    int insertVersion(@Param("id") String id, @Param("documentId") String documentId, @Param("number") int number,
                      @Param("title") String title, @Param("rawContent") String rawContent,
                      @Param("fingerprint") String fingerprint, @Param("processing") String processing);

    @Insert("""
            INSERT INTO knowledge_ingestion_job (id, version_id, attempt, expected_revision)
            VALUES (CAST(#{id} AS uuid), CAST(#{versionId} AS uuid), #{attempt}, #{revision})
            """)
    int enqueue(@Param("id") String id, @Param("versionId") String versionId,
                @Param("attempt") int attempt, @Param("revision") long revision);

    @Update("""
            UPDATE knowledge_ingestion_job j SET status = 'SUPERSEDED', updated_at = now()
              FROM knowledge_document_version v
             WHERE j.version_id = v.id AND v.document_id = CAST(#{documentId} AS uuid)
               AND j.status IN ('PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING')
            """)
    int supersede(@Param("documentId") String documentId);

    @Update("""
            UPDATE knowledge_document
               SET active_version_id = NULL, offline_at = COALESCE(offline_at, now()), revision = revision + 1
             WHERE id = CAST(#{documentId} AS uuid)
            """)
    int offline(@Param("documentId") String documentId);

    @Insert("""
            INSERT INTO operation_audit_log (id, document_id, version_id, request_id, action, entrypoint, result)
             VALUES (CAST(#{id} AS uuid), CAST(#{documentId} AS uuid), CAST(#{versionId} AS uuid),
                     #{requestId}, #{action}, #{entrypoint}, #{result})
            """)
    int audit(@Param("id") String id, @Param("documentId") String documentId, @Param("versionId") String versionId,
              @Param("requestId") String requestId, @Param("action") String action,
              @Param("entrypoint") String entrypoint, @Param("result") String result);

    @Select(DOCUMENT_SUMMARY + " ORDER BY d.created_at DESC, d.id DESC LIMIT #{size} OFFSET #{offset}")
    List<Summary> documents(@Param("baseId") String baseId, @Param("size") int size, @Param("offset") long offset);

    @Select(DOCUMENT_SUMMARY + " AND d.id = CAST(#{id} AS uuid)")
    Summary document(@Param("baseId") String baseId, @Param("id") String id);

    @Select("SELECT count(*) FROM knowledge_document WHERE base_id = CAST(#{baseId} AS uuid)")
    long countDocuments(@Param("baseId") String baseId);

    @Select("SELECT raw_content FROM knowledge_document_version WHERE id = CAST(#{versionId} AS uuid)")
    String rawContent(@Param("versionId") String versionId);

    @Select("""
            SELECT j.id::text AS job_id, d.id::text AS document_id, v.id::text AS version_id, j.status, j.error_code, j.attempt,
                   j.expected_revision
              FROM knowledge_ingestion_job j
              JOIN knowledge_document_version v ON v.id = j.version_id
              JOIN knowledge_document d ON d.id = v.document_id
             WHERE j.id = CAST(#{id} AS uuid) AND d.base_id = CAST(#{baseId} AS uuid)
            """)
    JobRow job(@Param("baseId") String baseId, @Param("id") String id);

    @Select(value = """
            WITH next_job AS (
                SELECT j.id FROM knowledge_ingestion_job j
                  JOIN knowledge_document_version v ON v.id = j.version_id
                  JOIN knowledge_document d ON d.id = v.document_id
                  JOIN knowledge_base b ON b.id = d.base_id
                 WHERE j.status = 'PENDING' AND b.status = 'ENABLED'
                   AND b.tenant_key = 'local' AND b.visibility = 'PUBLIC'
                 ORDER BY j.created_at, j.id
                 LIMIT 1 FOR UPDATE OF j SKIP LOCKED
            )
            UPDATE knowledge_ingestion_job j SET status = 'PARSING', updated_at = now()
              FROM next_job WHERE j.id = next_job.id
            RETURNING j.id::text
            """, affectData = true)
    String claim();

    @Select("""
            SELECT v.document_id::text AS document_id, v.id::text AS version_id, j.expected_revision AS revision, v.title, v.raw_content,
                   v.profile ->> 'processing' AS processing, b.embedding_profile ->> 'digest' AS base_digest,
                   COALESCE((
                       SELECT a.request_id FROM operation_audit_log a
                        WHERE a.document_id = v.document_id AND a.version_id = v.id
                          AND a.action IN ('IMPORT', 'REIMPORT', 'RETRY') AND a.result = 'SUCCESS'
                        ORDER BY a.created_at DESC, a.id DESC LIMIT 1
                   ), j.id::text) AS request_id, b.id::text AS base_id
              FROM knowledge_ingestion_job j
              JOIN knowledge_document_version v ON v.id = j.version_id
              JOIN knowledge_document d ON d.id = v.document_id
              JOIN knowledge_base b ON b.id = d.base_id
             WHERE j.id = CAST(#{jobId} AS uuid) AND j.status = 'PARSING'
               AND d.revision = j.expected_revision AND b.status = 'ENABLED'
               AND b.tenant_key = 'local' AND b.visibility = 'PUBLIC'
            """)
    Work work(@Param("jobId") String jobId);

    @Update("""
            UPDATE knowledge_ingestion_job
               SET status = #{to}, error_code = #{errorCode}, updated_at = now()
             WHERE id = CAST(#{id} AS uuid) AND status = #{from}
            """)
    int transition(@Param("id") String id, @Param("from") String from,
                   @Param("to") String to, @Param("errorCode") String errorCode);

    @Update("""
            UPDATE knowledge_ingestion_job SET status = 'FAILED', error_code = #{errorCode}, updated_at = now()
             WHERE id = CAST(#{jobId} AS uuid) AND status IN ('PARSING', 'EMBEDDING', 'PUBLISHING')
            """)
    int fail(@Param("jobId") String jobId, @Param("errorCode") String errorCode);

    @Update("""
            UPDATE knowledge_ingestion_job j SET status = 'FAILED', error_code = 'WORKER_INTERRUPTED', updated_at = now()
              FROM knowledge_document_version v JOIN knowledge_document d ON d.id = v.document_id
              JOIN knowledge_base b ON b.id = d.base_id
             WHERE j.version_id = v.id AND j.status IN ('PARSING', 'EMBEDDING', 'PUBLISHING')
               AND b.tenant_key = 'local' AND b.visibility = 'PUBLIC'
            """)
    int recoverInterrupted();

    @Update("""
            UPDATE knowledge_base
               SET embedding_profile = jsonb_build_object('digest', CAST(#{digest} AS text),
                   'dimensions', 1024, 'preprocessing', CAST(#{processing} AS text))
             WHERE id = CAST(#{baseId} AS uuid) AND status = 'ENABLED' AND (embedding_profile = '{}'::jsonb OR
                       (embedding_profile ->> 'digest' = #{digest}
                        AND embedding_profile ->> 'dimensions' = '1024'
                        AND embedding_profile ->> 'preprocessing' = #{processing}))
            """)
    int bindEmbeddingProfile(@Param("baseId") String baseId, @Param("digest") String digest,
                             @Param("processing") String processing);

    @Update("""
            UPDATE knowledge_document SET active_version_id = CAST(#{versionId} AS uuid), offline_at = NULL
             WHERE id = CAST(#{documentId} AS uuid) AND revision = #{revision}
            """)
    int publish(@Param("documentId") String documentId, @Param("versionId") String versionId,
                @Param("revision") long revision);

    record BaseRow(String baseId, String status) {
        boolean enabled() {
            return "ENABLED".equals(status);
        }
    }

    record DocumentLock(String documentId, long revision, String activeVersionId, boolean offline) {
    }

    record Target(String jobId, String versionId, int versionNo, int attempt, long expectedRevision,
                  String status, String errorCode, String fingerprint, String processing) {
    }

    record JobRow(String jobId, String documentId, String versionId, String status, String errorCode,
                  int attempt, long expectedRevision) {
    }

    record Work(String documentId, String versionId, long revision, String title, String rawContent,
                String processing, String baseDigest, String requestId, String baseId) {
    }

    record Summary(String documentId, String title, String sourceUrl, String platform, String appliesTo,
                   String activeVersionId, boolean offline, String jobId, String versionId, String status,
                   String errorCode, String baseId) {
    }
}
