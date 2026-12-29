package io.llmmatrix.platform.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HarnessStore {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final SearchService search;

    public HarnessStore(JdbcClient db, ObjectMapper json, SearchService search) {
        this.db = db;
        this.json = json;
        this.search = search;
    }

    public record Command(String action, UUID owner, UUID sessionId, UUID turnId, UUID runId,
                          long version, String fingerprint, int seconds, JsonNode payload, JsonNode memory, String runtime, String termination) {
        public Command(String action, UUID owner, UUID sessionId, UUID turnId, UUID runId, long version,
                       String fingerprint, int seconds, JsonNode payload, JsonNode memory) {
            this(action,owner,sessionId,turnId,runId,version,fingerprint,seconds,payload,memory,null,null);
        }
    }

    private static final Set<String> FAILURE_CODES=Set.of("PLATFORM_ERROR","MODEL_LIMIT","DEADLINE",
            "REPEATED_TOOL","DISCONNECTED","INVALID_TOOL","RUNTIME_ERROR");

    static String failureReason(String state, String reason) {
        if ("CANCELLED".equals(state)) return "CANCELLED";
        return reason != null && FAILURE_CODES.contains(reason) ? reason : "FAILED";
    }

    private static final String THREADS = """
        SELECT t.id,t.revision,(extract(epoch FROM t.updated_at)*1000)::bigint AS updated,
          (SELECT turn_id FROM harness_run WHERE thread_id=t.id AND state='RUNNING') AS active,
          (SELECT left(payload->>'question',80) FROM harness_run WHERE thread_id=t.id
             AND payload IS NOT NULL ORDER BY revision LIMIT 1) AS title
        FROM harness_thread t WHERE t.owner_key=? AND t.app=? AND t.updated_at>now()-interval '30 days'
        """;
    private static final String INTERRUPT = """
        UPDATE harness_run SET state='INTERRUPTED',termination='DEADLINE',finished_at=now()
        WHERE state='RUNNING' AND deadline<=clock_timestamp()
        """;

    @Transactional
    public Object execute(Command c) {
        if (RequestContext.caller() != RequestContext.Caller.ENGAGELAB_MA && !general())
            throw new ApiException(403,"FORBIDDEN","无权访问");
        if (c.owner == null || c.action == null) throw invalid();
        String app = RequestContext.applicationCode();
        // Serialize only short metadata transitions, never retrieval or generation.
        db.sql("SELECT pg_advisory_xact_lock(?)").param(c.owner.getMostSignificantBits())
                .query((r,n) -> true).single();
        db.sql(INTERRUPT + " AND owner_key=? AND app=?").params(c.owner,app).update();
        return switch (c.action) {
            case "list" -> Map.of("items", db.sql(THREADS + " ORDER BY updated_at DESC LIMIT 20")
                    .params(c.owner,app).query((r,n) -> {
                        var item = json.createObjectNode().put("sessionId",r.getString("id"))
                                .put("version",r.getLong("revision")).put("updated",r.getLong("updated"))
                                .put("count",Math.min(50,r.getLong("revision")))
                                .put("title",Objects.requireNonNullElse(r.getString("title"),"新会话"));
                        if (r.getString("active") != null) item.put("activeTurnId",r.getString("active"));
                        return item;
                    }).list());
            case "begin" -> begin(c,app);
            case "detail" -> detail(c,app);
            case "delete" -> {
                owned(c,app);
                erase(c.sessionId);
                yield Map.of();
            }
            case "status","cancel","commit","fail" -> transition(c,app);
            default -> throw invalid();
        };
    }

    private long owned(Command c, String app) {
        if (c.sessionId == null) throw invalid();
        return db.sql("SELECT revision FROM harness_thread WHERE id=? AND owner_key=? AND app=? "
                + "AND updated_at>now()-interval '30 days' FOR UPDATE")
                .params(c.sessionId,c.owner,app).query(Long.class).optional().orElseThrow(HarnessStore::missing);
    }

    private Object begin(Command c, String app) {
        if (c.turnId == null || c.fingerprint == null || !c.fingerprint.matches("[0-9a-f]{64}")) throw invalid();
        var prior = db.sql("SELECT request_hash FROM harness_run WHERE owner_key=? AND app=? AND turn_id=?")
                .params(c.owner,app,c.turnId).query(String.class).optional();
        if (prior.isPresent()) {
            if (!prior.get().equals(c.fingerprint)) throw conflict();
            throw new ApiException(409,"DUPLICATE_TURN","本轮已经受理，请查询执行状态。");
        }
        UUID id = c.sessionId;
        if (id == null) {
            if (c.version != 0) throw conflict();
            id = UUID.randomUUID();
            db.sql("INSERT INTO harness_thread(id,owner_key,app) VALUES(?,?,?)").params(id,c.owner,app).update();
        } else if (owned(c,app) != c.version || db.sql(
                "SELECT EXISTS(SELECT 1 FROM harness_run WHERE thread_id=? AND state='RUNNING')")
                .param(id).query(Boolean.class).single()) throw conflict();
        UUID run = UUID.randomUUID();
        db.sql("""
            INSERT INTO harness_run(run_id,owner_key,app,turn_id,thread_id,request_hash,trace_id,state,deadline,runtime)
            VALUES(?,?,?,?,?,?,?,'RUNNING',clock_timestamp()+make_interval(secs=>?),?)
            """).params(run,c.owner,app,c.turnId,id,c.fingerprint,RequestContext.traceId(),
                    Math.clamp(c.seconds,1,300),general() && ("java".equals(c.runtime)||"dsh".equals(c.runtime)) ? c.runtime : null).update();
        String memory = db.sql("UPDATE harness_thread SET updated_at=clock_timestamp() WHERE id=? RETURNING memory::text")
                .param(id).query(String.class).single();
        for (UUID old : db.sql("SELECT id FROM harness_thread WHERE owner_key=? AND app=? ORDER BY updated_at DESC OFFSET 20")
                .params(c.owner,app).query(UUID.class).list()) erase(old);
        return Map.of("sessionId",id,"runId",run,"memory",parse(memory));
    }

    private Object transition(Command c, String app) {
        if (c.turnId == null) throw invalid();
        var row = db.sql("""
            SELECT r.run_id,r.thread_id,r.state,t.revision,t.memory::text AS previous_memory FROM harness_run r JOIN harness_thread t ON t.id=r.thread_id
            WHERE r.owner_key=? AND r.app=? AND r.turn_id=? AND t.updated_at>now()-interval '30 days'
            FOR UPDATE OF r,t
            """).params(c.owner,app,c.turnId).query((r,n) -> new Run(r.getObject(1,UUID.class),
                    r.getObject(2,UUID.class),r.getString(3),r.getLong(4),r.getString("previous_memory"))).optional().orElseThrow(HarnessStore::missing);
        String state = row.state;
        long revision = row.version;
        if (c.action.equals("commit") || c.action.equals("fail")) {
            if (!row.run.equals(c.runId) || !state.equals("RUNNING") || revision != c.version) throw conflict();
            if (c.action.equals("commit")) {
                if (c.payload == null || !c.payload.isObject() || c.memory == null || !c.memory.isObject()
                        || !visible(c.payload, visibleReferences(List.of(c.payload)))) throw conflict();
                revision++;
                ObjectNode stored = ((ObjectNode) c.payload).deepCopy();
                var snapshots = stored.putObject("diagnosticMemory");
                snapshots.set("before", memorySnapshot(parse(row.previousMemory)));
                snapshots.set("after", memorySnapshot(c.memory));
                db.sql("UPDATE harness_thread SET revision=?,memory=cast(? as jsonb),updated_at=clock_timestamp() WHERE id=?")
                        .params(revision,c.memory.toString(),row.thread).update();
                int changed = db.sql("""
                    UPDATE harness_run SET state='COMPLETED',termination='ANSWER',payload=cast(? as jsonb),revision=?,finished_at=clock_timestamp()
                    WHERE run_id=? AND deadline>clock_timestamp()
                    """).params(stored.toString(),revision,row.run).update();
                if (changed != 1) throw conflict();
                db.sql("UPDATE harness_run SET payload=NULL WHERE thread_id=? AND revision<=? AND payload IS NOT NULL")
                        .params(row.thread,revision-50).update();
                state = "COMPLETED";
            } else state = "FAILED";
        } else if (c.action.equals("cancel") && state.equals("RUNNING")) state = "CANCELLED";
        if (!state.equals(row.state) && !state.equals("COMPLETED"))
            db.sql("UPDATE harness_run SET state=?,termination=?,finished_at=now() WHERE run_id=?")
                .params(state,failureReason(state,c.termination),row.run).update();
        return Map.of("sessionId",row.thread,"turnId",c.turnId,"state",state,"version",revision);
    }

    private record Run(UUID run, UUID thread, String state, long version, String previousMemory) {}

    private ObjectNode memorySnapshot(JsonNode memory) {
        var snapshot = json.createObjectNode().put("pending", memory.path("pending").asBoolean(false));
        var slots = memory.path("slots");
        if (slots.isObject()) snapshot.set("slots", slots);
        return snapshot;
    }

    private boolean general() {
        return "general-assistant".equals(RequestContext.applicationCode());
    }

    private Map<UUID,UUID> visibleReferences(List<JsonNode> payloads) {
        if (general()) return Map.of();
        Set<UUID> chunks = new HashSet<>();
        for (var payload : payloads) {
            for (var ref : payload.path("answer").path("citations")) {
                UUID id = referenceId(ref.path("chunkId"));
                if (id != null) chunks.add(id);
            }
        }
        return search.visibleVersions(chunks);
    }

    private static UUID referenceId(JsonNode value) {
        if (!value.isTextual() || value.textValue().length() != 36) return null;
        try { return UUID.fromString(value.textValue()); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private boolean visible(JsonNode payload, Map<UUID,UUID> versions) {
        var answer = payload.path("answer");
        var refs = answer.path("citations");
        if (!refs.isArray()) return false;
        String status = answer.path("status").asText();
        if (!status.equals("ANSWERED"))
            return refs.isEmpty() && Set.of("CLARIFICATION_REQUIRED","INSUFFICIENT_EVIDENCE").contains(status);
        if (general()) return refs.isEmpty() && answer.path("answer").isTextual();
        if (refs.isEmpty()) return false;
        for (var ref : refs) {
            UUID chunk = referenceId(ref.path("chunkId"));
            UUID version = referenceId(ref.path("versionId"));
            if (chunk == null || version == null || !version.equals(versions.get(chunk))) return false;
        }
        return true;
    }

    private Object detail(Command c, String app) {
        long version = owned(c,app);
        var response = json.createObjectNode().put("sessionId",c.sessionId.toString()).put("version",version);
        var turns = response.putArray("turns");
        db.sql("SELECT turn_id FROM harness_run WHERE thread_id=? AND state='RUNNING'")
                .param(c.sessionId).query(String.class).optional().ifPresent(id -> response.put("activeTurnId",id));
        var rows = db.sql("SELECT payload::text FROM harness_run WHERE thread_id=? AND payload IS NOT NULL ORDER BY revision")
                .param(c.sessionId).query(String.class).list();
        var payloads = rows.stream().map(this::parse).toList();
        var versions = visibleReferences(payloads);
        for (JsonNode row : payloads) {
            var payload = (ObjectNode) row;
            payload.remove("diagnosticMemory");
            if (!visible(payload,versions)) {
                payload.putArray("progress");
                payload.putObject("answer").put("status","INSUFFICIENT_EVIDENCE").put("requestId","")
                        .put("answer","原依据已变更或不可访问，历史回答已隐藏。").putArray("citations");
            }
            turns.add(payload);
        }
        return response;
    }

    private JsonNode parse(String raw) {
        try { return json.readTree(raw); }
        catch (java.io.IOException e) { throw new IllegalStateException("Invalid history"); }
    }

    private void erase(UUID id) {
        db.sql("""
            UPDATE harness_run SET payload=NULL,thread_id=NULL,
            termination=CASE WHEN state='RUNNING' THEN 'CANCELLED' ELSE termination END,
            state=CASE WHEN state='RUNNING' THEN 'CANCELLED' ELSE state END,
            finished_at=coalesce(finished_at,now()) WHERE thread_id=?
            """).param(id).update();
        db.sql("DELETE FROM harness_thread WHERE id=?").param(id).update();
    }

    @Scheduled(fixedDelay=60000)
    @Transactional
    public void cleanup() {
        db.sql(INTERRUPT).update();
        for (UUID id : db.sql("SELECT id FROM harness_thread WHERE updated_at<=now()-interval '30 days' LIMIT 100 FOR UPDATE SKIP LOCKED")
                .query(UUID.class).list()) erase(id);
        db.sql("DELETE FROM harness_run WHERE started_at<now()-interval '30 days' AND payload IS NULL AND state<>'RUNNING'").update();
    }

    private static ApiException missing() { return new ApiException(404,"NOT_FOUND","未找到会话或执行"); }
    private static ApiException conflict() { return new ApiException(409,"STATE_CONFLICT","状态已变化，请刷新会话。"); }
    private static ApiException invalid() { return new ApiException(400,"INVALID_REQUEST","请求参数错误"); }
}
