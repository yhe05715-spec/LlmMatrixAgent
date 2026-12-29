package io.llmmatrix.platform.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.platform.api.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogService {
    private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9-]{1,63}");
    private static final ObjectMapper AUDIT_JSON = new ObjectMapper();
    private static final String BASES = """
            SELECT b.id, b.code, b.name, b.description, b.status, b.revision,
                   (SELECT count(*) FROM knowledge_document d
                      WHERE d.base_id = b.id AND d.active_version_id IS NOT NULL) AS document_count,
                   (SELECT count(*) FROM application_knowledge_base k
                      WHERE k.tenant_key = b.tenant_key AND k.base_id = b.id) AS application_count
              FROM knowledge_base b
             WHERE b.tenant_key = 'local' AND b.visibility = 'PUBLIC'
            """;
    private static final String APPLICATIONS = """
            SELECT a.id, a.code, a.name, a.enabled, a.revision,
                   ARRAY(SELECT k.base_id::text FROM application_knowledge_base k
                          WHERE k.tenant_key = a.tenant_key AND k.application_id = a.id
                          ORDER BY k.base_id) AS base_ids,
                   ARRAY(SELECT b.id::text FROM application_knowledge_base k
                          JOIN knowledge_base b ON (b.tenant_key, b.id) = (k.tenant_key, k.base_id)
                          WHERE k.tenant_key = a.tenant_key AND k.application_id = a.id AND a.enabled
                            AND b.visibility = 'PUBLIC' AND b.status = 'ENABLED'
                          ORDER BY b.id) AS effective_base_ids
              FROM ai_application a
             WHERE a.tenant_key = 'local'
            """;

    private final JdbcClient jdbc;

    public CatalogService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public enum BaseStatus {
        ENABLED, DISABLED, ARCHIVED;

        boolean canChangeTo(BaseStatus next) {
            return this == next || this == DISABLED || next == DISABLED;
        }
    }

    public record Base(UUID id, String code, String name, String description, BaseStatus status,
                       long revision, long documentCount, long applicationCount) {}

    public record NewBase(String code, String name, String description) {}

    public record EditBase(String name, String description, BaseStatus status, Long revision) {}

    public record Application(UUID id, String code, String name, boolean enabled, long revision,
                              List<UUID> baseIds, List<UUID> effectiveBaseIds) {}

    public record NewApplication(String code, String name) {}

    public record ApplicationStatus(Long revision, boolean enabled) {}

    public record Bindings(Long revision, List<UUID> baseIds) {}

    private record BaseVersion(BaseStatus status, long revision, String name, String description) {}

    public List<Base> listBases() {
        return jdbc.sql(BASES + " ORDER BY b.code").query(CatalogService::base).list();
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Base createBase(NewBase input, String requestId) {
        validateBaseText(input.name(), input.description());
        if (input.code() == null || !CODE.matcher(input.code()).matches()) {
            throw invalid("知识库编码格式错误");
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO knowledge_base (id, tenant_key, code, name, description, embedding_profile)
                VALUES (:id, 'local', :code, :name, :description, '{}'::jsonb)
                ON CONFLICT (tenant_key, code) DO NOTHING
                """).param("id", id).param("code", input.code()).param("name", input.name())
                .param("description", input.description()).update();
        if (inserted == 0) {
            jdbc.sql("SELECT id FROM knowledge_base WHERE tenant_key = 'local' AND code = :code")
                    .param("code", input.code()).query(UUID.class).optional()
                    .ifPresent(existing -> audit(existing, null, requestId, "CREATE_BASE", "REJECTED",
                            Map.of("reason", "DUPLICATE_CODE", "code", input.code())));
            throw conflict("知识库编码已存在");
        }
        audit(id, null, requestId, "CREATE_BASE", "SUCCESS", Map.of("code", input.code(), "revision", 1));
        return getBase(id);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Base editBase(UUID id, EditBase input, String requestId) {
        validateBaseText(input.name(), input.description());
        validateRevision(input.revision());
        if (input.status() == null) {
            throw invalid("必须提供知识库状态");
        }
        var current = jdbc.sql("""
                SELECT status, revision, name, description FROM knowledge_base
                 WHERE id = :id AND tenant_key = 'local' AND visibility = 'PUBLIC' FOR UPDATE
                """).param("id", id).query((rs, row) -> new BaseVersion(BaseStatus.valueOf(rs.getString("status")),
                        rs.getLong("revision"), rs.getString("name"), rs.getString("description")))
                .optional().orElseThrow(() -> notFound("知识库不存在"));
        // Rejections precede the mutation so the transaction can commit only the corresponding audit.
        if (current.revision() != input.revision()) {
            audit(id, null, requestId, "EDIT_BASE", "REJECTED",
                    Map.of("reason", "STALE_REVISION", "requestedRevision", input.revision(),
                            "revision", current.revision()));
            throw conflict("知识库已变更，请刷新后重试");
        }
        if (!current.status().canChangeTo(input.status())) {
            audit(id, null, requestId, "EDIT_BASE", "REJECTED",
                    Map.of("reason", "INVALID_TRANSITION", "status", current.status(), "requestedStatus", input.status()));
            throw conflict("归档知识库与启用知识库之间必须经过停用状态");
        }
        if (input.status() == BaseStatus.ARCHIVED && current.status() != BaseStatus.ARCHIVED && blocksArchive(id)) {
            audit(id, null, requestId, "EDIT_BASE", "REJECTED", Map.of("reason", "ARCHIVE_BLOCKED"));
            throw conflict("归档前须解除所有应用绑定并等待入库任务结束");
        }
        jdbc.sql("""
                UPDATE knowledge_base SET name = :name, description = :description, status = :status,
                                          revision = revision + 1, updated_at = now()
                 WHERE id = :id
                """).param("id", id).param("name", input.name()).param("description", input.description())
                .param("status", input.status().name()).update();
        if (current.status() == BaseStatus.ENABLED && input.status() == BaseStatus.DISABLED) {
            // The base row stays locked through cancellation, so restore cannot release an earlier attempt.
            jdbc.sql("""
                    UPDATE knowledge_ingestion_job j
                       SET status = 'FAILED', error_code = 'BASE_DISABLED', updated_at = now()
                      FROM knowledge_document_version v JOIN knowledge_document d ON d.id = v.document_id
                     WHERE j.version_id = v.id AND d.base_id = :id
                       AND j.status IN ('PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING')
                    """).param("id", id).update();
        }
        audit(id, null, requestId, "EDIT_BASE", "SUCCESS", Map.of(
                "previousStatus", current.status(), "status", input.status(), "revision", current.revision() + 1,
                "nameChanged", !current.name().equals(input.name()),
                "descriptionChanged", !current.description().equals(input.description())));
        return getBase(id);
    }

    public List<Application> listApplications() {
        return jdbc.sql(APPLICATIONS + " ORDER BY a.code").query(CatalogService::application).list();
    }

    @Transactional
    public Application createApplication(NewApplication input, String requestId) {
        String name = input.name() == null ? "" : input.name().strip();
        String code = input.code();
        if (name.isBlank() || name.indexOf(0) >= 0 || name.codePointCount(0, name.length()) > 80) {
            throw invalid("应用名称须包含 1 到 80 个字符");
        }
        if (code == null || !CODE.matcher(code).matches()
                || Set.of("jpush-support", "engagelab-ma", "private-test", "local-admin", "anonymous", "ingestion", "dynamic-public").contains(code)) {
            throw invalid("应用编码须以小写字母开头，包含 2 到 64 个小写字母、数字或连字符，且不可使用保留编码");
        }
        UUID id = UUID.randomUUID();
        int inserted = jdbc.sql("""
                INSERT INTO ai_application (id, tenant_key, code, name)
                VALUES (:id, 'local', :code, :name) ON CONFLICT (tenant_key, code) DO NOTHING
                """).param("id", id).param("code", code).param("name", name).update();
        if (inserted != 1) throw conflict("应用编码已存在");
        audit(null, id, requestId, "CREATE_APPLICATION", "SUCCESS", Map.of("code", code));
        return getApplication(id);
    }

    @Transactional
    public Application setApplicationStatus(UUID id, ApplicationStatus input, String requestId) {
        validateRevision(input.revision());
        int changed = jdbc.sql("""
                UPDATE ai_application SET enabled=:enabled, revision=revision+1, updated_at=now()
                WHERE id=:id AND tenant_key='local' AND revision=:revision
                """).param("id", id).param("enabled", input.enabled())
                .param("revision", input.revision()).update();
        var result = getApplication(id);
        if (changed != 1) throw conflict("应用已变更，请刷新后重试");
        audit(null, id, requestId, "SET_APPLICATION_STATUS", "SUCCESS",
                Map.of("enabled", result.enabled(), "revision", result.revision()));
        return result;
    }

    private Application getApplication(UUID id) {
        return jdbc.sql(APPLICATIONS + " AND a.id = :id").param("id", id)
                .query(CatalogService::application).optional().orElseThrow(() -> notFound("应用不存在"));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Application replaceBindings(UUID id, Bindings input, String requestId) {
        validateRevision(input.revision());
        if (input.baseIds() == null || input.baseIds().stream().anyMatch(Objects::isNull)
                || new HashSet<>(input.baseIds()).size() != input.baseIds().size()) {
            throw invalid("必须提供且不得重复指定知识库 ID");
        }
        long revision = jdbc.sql("""
                SELECT revision FROM ai_application WHERE id = :id AND tenant_key = 'local' FOR UPDATE
                """).param("id", id).query(Long.class).optional().orElseThrow(() -> notFound("应用不存在"));
        if (revision != input.revision()) {
            audit(null, id, requestId, "REPLACE_BINDINGS", "REJECTED",
                    Map.of("reason", "STALE_REVISION", "requestedRevision", input.revision(), "revision", revision));
            throw conflict("应用绑定已变更，请刷新后重试");
        }

        List<UUID> previous = jdbc.sql("""
                SELECT base_id FROM application_knowledge_base
                 WHERE tenant_key = 'local' AND application_id = :id ORDER BY base_id
                """).param("id", id).query(UUID.class).list();
        Set<UUID> existing = Set.copyOf(previous);
        Set<UUID> affected = new HashSet<>(existing);
        affected.addAll(input.baseIds());
        Map<UUID, BaseStatus> locked = lockBases(affected);
        for (UUID baseId : input.baseIds()) {
            BaseStatus status = locked.get(baseId);
            if (status == null) {
                audit(null, id, requestId, "REPLACE_BINDINGS", "REJECTED",
                        Map.of("reason", "BASE_NOT_FOUND", "baseId", baseId));
                throw notFound("指定的知识库不存在");
            }
            if (status == BaseStatus.ARCHIVED || (status == BaseStatus.DISABLED && !existing.contains(baseId))) {
                audit(null, id, requestId, "REPLACE_BINDINGS", "REJECTED",
                        Map.of("reason", "BASE_UNAVAILABLE", "baseId", baseId, "status", status));
                throw conflict("只能新增已启用知识库的绑定");
            }
        }

        var requested = Set.copyOf(input.baseIds());
        var removed = previous.stream().filter(baseId -> !requested.contains(baseId)).toList();
        var added = input.baseIds().stream().filter(baseId -> !existing.contains(baseId)).toList();
        if (!removed.isEmpty()) {
            jdbc.sql("""
                    DELETE FROM application_knowledge_base
                     WHERE tenant_key = 'local' AND application_id = :id AND base_id IN (:baseIds)
                    """).param("id", id).param("baseIds", removed).update();
        }
        if (!added.isEmpty()) {
            jdbc.sql("""
                    INSERT INTO application_knowledge_base (tenant_key, application_id, base_id)
                    SELECT tenant_key, :id, id FROM knowledge_base
                     WHERE tenant_key = 'local' AND id IN (:baseIds)
                    """).param("id", id).param("baseIds", added).update();
        }
        jdbc.sql("UPDATE ai_application SET revision = revision + 1, updated_at = now() WHERE id = :id")
                .param("id", id).update();
        var result = jdbc.sql(APPLICATIONS + " AND a.id = :id").param("id", id)
                .query(CatalogService::application).single();
        audit(null, id, requestId, "REPLACE_BINDINGS", "SUCCESS",
                Map.of("previousBaseIds", previous, "baseIds", result.baseIds(), "revision", result.revision()));
        return result;
    }

    private Base getBase(UUID id) {
        return jdbc.sql(BASES + " AND b.id = :id").param("id", id).query(CatalogService::base).single();
    }

    private boolean blocksArchive(UUID id) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM application_knowledge_base
                                WHERE tenant_key = 'local' AND base_id = :id)
                    OR EXISTS (SELECT 1 FROM knowledge_document d
                                JOIN knowledge_document_version v ON v.document_id = d.id
                                JOIN knowledge_ingestion_job j ON j.version_id = v.id
                               WHERE d.base_id = :id
                                 AND j.status IN ('PENDING', 'PARSING', 'EMBEDDING', 'PUBLISHING'))
                """).param("id", id).query(Boolean.class).single();
    }

    private Map<UUID, BaseStatus> lockBases(Set<UUID> ids) {
        Map<UUID, BaseStatus> locked = new HashMap<>();
        if (!ids.isEmpty()) {
            // Every replacement takes its base locks in the same order and shares them with status edits.
            jdbc.sql("""
                    SELECT id, status FROM knowledge_base
                     WHERE tenant_key = 'local' AND visibility = 'PUBLIC' AND id IN (:ids)
                     ORDER BY id FOR UPDATE
                    """).param("ids", ids).query((rs, row) -> Map.entry(
                            rs.getObject("id", UUID.class), BaseStatus.valueOf(rs.getString("status"))))
                    .list().forEach(entry -> locked.put(entry.getKey(), entry.getValue()));
        }
        return locked;
    }

    void audit(UUID baseId, UUID applicationId, String requestId, String action, String result,
                       Map<String, ?> details) {
        try {
            jdbc.sql("""
                    INSERT INTO operation_audit_log (id, base_id, application_id, request_id, action,
                                                     entrypoint, result, details)
                    VALUES (:id, :baseId, :applicationId, :requestId, :action,
                            'LOCAL_ADMIN', :result, CAST(:details AS jsonb))
                    """).param("id", UUID.randomUUID()).param("baseId", baseId, Types.OTHER)
                    .param("applicationId", applicationId, Types.OTHER).param("requestId", requestId)
                    .param("action", action).param("result", result)
                    .param("details", AUDIT_JSON.writeValueAsString(details)).update();
        } catch (JsonProcessingException invalidDetails) {
            throw new IllegalStateException("Cannot encode catalog audit details", invalidDetails);
        }
    }

    private static Base base(ResultSet rs, int row) throws SQLException {
        return new Base(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("description"), BaseStatus.valueOf(rs.getString("status")), rs.getLong("revision"),
                rs.getLong("document_count"), rs.getLong("application_count"));
    }

    private static Application application(ResultSet rs, int row) throws SQLException {
        return new Application(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getBoolean("enabled"), rs.getLong("revision"), uuidArray(rs, "base_ids"),
                uuidArray(rs, "effective_base_ids"));
    }

    private static List<UUID> uuidArray(ResultSet rs, String name) throws SQLException {
        var array = rs.getArray(name);
        try {
            return Arrays.stream((String[]) array.getArray()).map(UUID::fromString).toList();
        } finally {
            array.free();
        }
    }

    private static void validateBaseText(String name, String description) {
        if (name == null || name.isBlank() || name.indexOf(0) >= 0 || name.codePointCount(0, name.length()) > 80) {
            throw invalid("知识库名称须包含 1 到 80 个字符");
        }
        if (description == null || description.indexOf(0) >= 0
                || description.codePointCount(0, description.length()) > 500) {
            throw invalid("必须提供知识库说明，最多 500 个字符");
        }
    }

    private static void validateRevision(Long revision) {
        if (revision == null || revision < 1) {
            throw invalid("revision 须为正整数");
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "INVALID_REQUEST", message);
    }

    private static ApiException notFound(String message) {
        return new ApiException(404, "NOT_FOUND", message);
    }

    private static ApiException conflict(String message) {
        return new ApiException(409, "STATE_CONFLICT", message);
    }
}
