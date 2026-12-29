package io.llmmatrix.platform.diagnostics;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.llmmatrix.platform.api.ApiException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/developer")
@ConditionalOnProperty(name = "matrix.developer.enabled", havingValue = "true")
public class DeveloperController {
    private static final Map<String, Set<String>> SLOT_VALUES = Map.of(
        "topic", Set.of("自动化旅程", "渠道配置", "用户分群", "收入统计", "事件定义"),
        "component", Set.of("行为触发组件", "开始组件", "消息组件"),
        "channel", Set.of("邮件", "短信"),
        "trigger", Set.of("注册事件", "首次购买事件"),
        "exclude", Set.of("排除已购买用户"),
        "procedure", Set.of("创建用户旅程"),
        "productChoice", Set.of("MA")
    );
    private static final String CALL_FIELDS =
        "trace_id, job_id, app, purpose, split_part(model,'@',1) AS model, status, latency_ms, "
            + "input_tokens, output_tokens, created_at";
    private static final String CALL_ROWS = "SELECT " + CALL_FIELDS + " FROM matrix.model_call_log ";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public DeveloperController(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping("/status")
    public ResponseEntity<?> status() {
        return result(Map.of("enabled", true));
    }

    @GetMapping("/schema")
    @Transactional(readOnly = true)
    public ResponseEntity<?> schema() {
        return result(jdbc.sql("""
            SELECT t.relname AS name,
                (SELECT jsonb_agg(jsonb_build_object('name',a.attname,'type',format_type(a.atttypid,a.atttypmod),
                    'notNull',a.attnotnull) ORDER BY a.attnum)
                    FROM pg_attribute a WHERE a.attrelid=t.oid AND a.attnum>0 AND NOT a.attisdropped)::text AS columns,
                (SELECT coalesce(jsonb_agg(jsonb_build_object('kind',k.contype,
                    'definition',pg_get_constraintdef(k.oid),'target',ref.relname,'name',k.conname,
                    'sourceColumns',ARRAY(SELECT a.attname FROM unnest(k.conkey) WITH ORDINALITY AS c(num, pos)
                        JOIN pg_attribute a ON a.attrelid=k.conrelid AND a.attnum=c.num ORDER BY c.pos),
                    'targetColumns',ARRAY(SELECT a.attname FROM unnest(k.confkey) WITH ORDINALITY AS c(num, pos)
                        JOIN pg_attribute a ON a.attrelid=k.confrelid AND a.attnum=c.num ORDER BY c.pos))
                    ORDER BY k.contype,k.conname),'[]'::jsonb)
                    FROM pg_constraint k LEFT JOIN pg_class ref ON ref.oid=k.confrelid
                    WHERE k.conrelid=t.oid AND k.contype IN ('p','f','u'))::text AS keys
            FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
            WHERE n.nspname='matrix' AND t.relkind='r' ORDER BY t.relname
            """).query((rs, row) -> Map.of("name", rs.getString("name"),
                "columns", parse(rs.getString("columns")), "keys", parse(rs.getString("keys")),
                "dataAvailable", TableDataReader.supported(rs.getString("name")))).list());
    }

    @GetMapping("/schema/{table}/rows")
    @Transactional(readOnly = true, timeout = 5)
    public ResponseEntity<?> tableRows(@PathVariable("table") String table,
            @RequestParam(name = "page", defaultValue = "1") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "match", required = false) String[] match) {
        return result(TableDataReader.read(jdbc, table, page, size, match));
    }

    @GetMapping("/evaluations")
    public ResponseEntity<?> evaluations() {
        return result(Map.of("reports", new EvaluationReports(json, java.nio.file.Path.of(".local")).read()));
    }

    @GetMapping("/recent")
    @Transactional(readOnly = true)
    public ResponseEntity<?> recent() {
        return result(Map.of(
            "runs", jdbc.sql("""
                SELECT trace_id, app, state, started_at,
                    coalesce(runtime,case when payload->>'runtime' in ('java','dsh') then payload->>'runtime' end,'UNRECORDED') AS runtime
                FROM matrix.harness_run
                WHERE started_at >= now() - interval '7 days' ORDER BY started_at DESC LIMIT 20
                """).query().listOfRows(),
            "jobs", jdbc.sql("""
                SELECT id, status, attempt, updated_at FROM matrix.knowledge_ingestion_job
                ORDER BY updated_at DESC LIMIT 20
                """).query().listOfRows()
        ));
    }

    @GetMapping("/traces/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<?> trace(@PathVariable("id") UUID id) {
        var runs = jdbc.sql("""
            SELECT r.run_id, r.thread_id, r.turn_id, r.state, r.started_at, r.finished_at, r.revision, r.app,
                coalesce(r.runtime,case when r.payload->>'runtime' in ('java','dsh') then r.payload->>'runtime' end,'UNRECORDED') AS runtime,
                coalesce(r.termination,'UNRECORDED') AS termination,
                r.payload IS NOT NULL AS payload_retained,
                r.payload->'answer'->>'status' AS answer_status,
                (r.payload->'diagnosticMemory')::text AS memory_data,
                coalesce((SELECT jsonb_agg(jsonb_build_object('stage',step->>'stage',
                    'elapsedMs',step->'elapsedMs','queryPresent',coalesce(length(step->>'query')>0,false),
                    'hitCount',coalesce(jsonb_array_length(step->'hits'),0)) ORDER BY ordinal)
                    FROM jsonb_array_elements(r.payload->'progress') WITH ORDINALITY AS p(step,ordinal) WHERE r.app <> 'general-assistant'),
                    '[]'::jsonb)::text AS stage_data,
                coalesce((SELECT jsonb_agg(jsonb_build_object('chunkId',item->>'chunkId','versionId',item->>'versionId'))
                    FROM jsonb_array_elements(r.payload->'answer'->'citations') AS c(item)),
                    '[]'::jsonb)::text AS citation_data
            FROM matrix.harness_run r WHERE r.trace_id=:trace ORDER BY r.started_at LIMIT 10
            """).param("trace", id.toString()).query().listOfRows();
        for (var run : runs) {
            var memoryData = (String) run.remove("memory_data");
            if (memoryData != null) {
                var memory = parse(memoryData);
                run.put("memory_diff", Map.of("before", safeMemory(memory.path("before")),
                    "after", safeMemory(memory.path("after"))));
            }
            run.put("rounds", diagnosticRows("""
                SELECT id, round_no, status, latency_ms, input_tokens, output_tokens, diagnostic::text AS snapshot
                FROM matrix.model_call_log WHERE run_id=? ORDER BY round_no,created_at,id LIMIT 32
                """, run.get("run_id")));
            run.put("tools", diagnosticRows("""
                SELECT id, tool_name, call_id, round_no, status, latency_ms, diagnostic::text AS snapshot
                FROM matrix.harness_tool_execution WHERE run_id=? ORDER BY created_at,id LIMIT 64
                """,run.get("run_id")));
            run.put("stages", parse((String) run.remove("stage_data")));
            run.put("citations", parse((String) run.remove("citation_data")));
        }
        var calls = jdbc.sql(CALL_ROWS + "WHERE trace_id=:trace ORDER BY created_at,id LIMIT 100")
            .param("trace", id.toString()).query().listOfRows();
        if (runs.isEmpty() && calls.isEmpty()) throw missing();
        return result(Map.of("id", id, "runs", runs, "calls", calls));
    }

    private java.util.List<Map<String,Object>> diagnosticRows(String sql,Object runId) {
        var rows=jdbc.sql(sql).param(runId).query().listOfRows();
        for(var row:rows){
            String snapshot=(String)row.remove("snapshot");
            if(snapshot!=null) row.put("diagnostic",DiagnosticProjection.safe(parse(snapshot)));
        }
        return rows;
    }

    @GetMapping("/sessions/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<?> session(@PathVariable("id") UUID id) {
        var session = jdbc.sql("""
            SELECT s.id, s.app, s.revision, s.updated_at, s.memory::text AS memory_json
            FROM matrix.harness_thread s WHERE s.id=:id AND s.updated_at>now()-interval '30 days'
            """).param("id", id).query().listOfRows().stream().findFirst().orElseThrow(DeveloperController::missing);
        JsonNode memory = parse((String) session.remove("memory_json"));
        session.putAll(safeMemory(memory));
        var runs = jdbc.sql("""
            SELECT turn_id, trace_id, state, revision, started_at, finished_at
            FROM matrix.harness_run WHERE thread_id=:id ORDER BY started_at DESC LIMIT 50
            """).param("id", id).query().listOfRows();
        return result(Map.of("session", session, "runs", runs));
    }

    @GetMapping("/jobs/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<?> job(@PathVariable("id") UUID id) {
        var job = jdbc.sql("""
            SELECT j.id, j.version_id, j.status, j.attempt, j.error_code, j.expected_revision, j.created_at, j.updated_at,
                d.id AS document_id, d.revision AS document_revision, d.active_version_id, v.version_no,
                d.offline_at IS NOT NULL AS is_offline,
                coalesce(d.active_version_id=v.id,false) AS version_is_active,
                (SELECT count(*) FROM matrix.knowledge_chunk c WHERE c.version_id=v.id) AS chunk_count,
                (SELECT vector_dims(c.embedding) FROM matrix.knowledge_chunk c WHERE c.version_id=v.id LIMIT 1)
                     AS vector_dimensions
            FROM matrix.knowledge_ingestion_job j JOIN matrix.knowledge_document_version v ON j.version_id=v.id
            JOIN matrix.knowledge_document d ON v.document_id=d.id WHERE j.id=:id
            """).param("id", id).query().listOfRows().stream().findFirst().orElseThrow(DeveloperController::missing);
        var stages = jdbc.sql("""
            SELECT status, error_code, recorded_at FROM matrix.knowledge_ingestion_stage
            WHERE job_id=:id ORDER BY id
            """).param("id", id).query().listOfRows();
        var calls = jdbc.sql(CALL_ROWS + "WHERE job_id=:id ORDER BY created_at,id LIMIT 100")
            .param("id", id).query().listOfRows();
        return result(Map.of("job", job, "stages", stages, "calls", calls));
    }

    @GetMapping("/models")
    @Transactional(readOnly = true)
    public ResponseEntity<?> models() {
        var totals = jdbc.sql("""
            SELECT split_part(model,'@',1) AS model, purpose, count(*) AS calls,
                count(*) FILTER (WHERE status<>'SUCCESS') AS unsuccessful,
                sum(input_tokens) AS input_tokens, sum(output_tokens) AS output_tokens,
                count(*) FILTER (WHERE input_tokens IS NULL) AS missing_input,
                count(*) FILTER (WHERE output_tokens IS NULL) AS missing_output,
                round(avg(latency_ms)) AS avg_latency_ms
            FROM matrix.model_call_log WHERE created_at>=now()-interval '7 days'
            GROUP BY 1,2 ORDER BY count(*) DESC,1,2
            """).query().listOfRows();
        var calls = jdbc.sql(CALL_ROWS + "WHERE created_at>=now()-interval '7 days' ORDER BY created_at DESC,id LIMIT 50")
            .query().listOfRows();
        return result(Map.of("days", 7, "totals", totals, "calls", calls));
    }

    private Map<String, Object> safeMemory(JsonNode memory) {
        var slots = json.createObjectNode();
        SLOT_VALUES.forEach((name, values) -> {
            JsonNode slot = memory.path("slots").path(name);
            String value = slot.path("value").asText();
            if (!values.contains(value)) return;
            ObjectNode field = slots.putObject(name).put("value", value);
            try {
                field.put("sourceTurn", UUID.fromString(slot.path("source").asText()).toString());
            } catch (IllegalArgumentException ignored) {
                // Older records can lack a persisted source turn.
            }
        });
        return Map.of("slots", slots, "pending", memory.path("pending").asBoolean(false));
    }

    private JsonNode parse(String text) {
        try {
            return json.readTree(text);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("Invalid diagnostic projection", error);
        }
    }

    private static ApiException missing() {
        return new ApiException(404, "DIAGNOSTIC_NOT_FOUND", "没有找到记录，可能已过期或被清理。");
    }

    private static ResponseEntity<?> result(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
