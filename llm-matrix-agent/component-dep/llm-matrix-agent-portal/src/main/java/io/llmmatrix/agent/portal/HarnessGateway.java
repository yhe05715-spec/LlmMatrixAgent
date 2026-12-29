package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.llmmatrix.agent.api.SupportChat.*;
import io.llmmatrix.agent.core.chat.SupportChatService;
import io.llmmatrix.agent.core.session.HarnessContext;
import io.llmmatrix.agent.core.session.SessionStore;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;

@RestController
public class HarnessGateway {
    private final ObjectMapper mapper;
    private final VisitorRequestPolicy policy;
    private final RestClient http;
    private final int budget;
    private final boolean enabled;
    private final Map<String,Thread> workers = new ConcurrentHashMap<>();

    public HarnessGateway(ObjectMapper mapper, VisitorRequestPolicy policy,
            @Value("${agent.platform-url}") String url,
            @Value("${agent.ma-platform-api-key}") String key,
            @Value("${AGENT_CONTEXT_BUDGET:4096}") int budget) {
        this.mapper = mapper;
        this.policy = policy;
        this.budget = Math.clamp(budget,256,8192);
        this.enabled = !key.isBlank();
        var factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder().baseUrl(url).requestFactory(factory)
                .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer " + key).build();
    }

    public record Action(String action, String agent, UUID sessionId, UUID turnId) {}
    public record Execution(UUID owner, UUID turn, long version, UUID run, SessionStore.Session session,
                            HarnessContext initial, String trace) {}

    private static UUID owner(String cookie) {
        return UUID.nameUUIDFromBytes(("matrix-server-history:" + cookie).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(value="/api/support/harness", consumes="application/json")
    public ResponseEntity<?> manage(@RequestBody Action action, HttpServletRequest request) {
        String trace = RequestIds.get(request);
        if (!policy.allowedOrigin(request)) return error(403,trace);
        var visitor = policy.visitor(request);
        if (visitor.created() || !"ma".equals(action.agent)) return error(404,trace);
        if (action.action == null || !Set.of("list","detail","delete","status","cancel").contains(action.action))
            return error(400,trace);
        UUID owner = owner(visitor.id());
        var command = command(action.action,owner,action.turnId);
        if (action.sessionId != null) command.put("sessionId",action.sessionId.toString());
        try {
            var result = call(command,trace);
            if (action.action.equals("cancel") && "CANCELLED".equals(result.path("state").asText())) {
                Thread worker = workers.get(owner + ":" + action.turnId);
                if (worker != null) worker.interrupt();
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
        } catch (RestClientException failure) { return failure(failure,trace); }
    }

    private ObjectNode command(String action, UUID owner, UUID turn) {
        var result = mapper.createObjectNode().put("owner",owner.toString()).put("action",action);
        if (turn != null) result.put("turnId",turn.toString());
        return result;
    }

    private JsonNode call(ObjectNode command,String trace) {
        if (!enabled) throw new RestClientException("MA unavailable");
        JsonNode result = http.post().uri("/api/v1/harness").header("X-Trace-Id",trace)
                .contentType(MediaType.APPLICATION_JSON).body(command).retrieve().body(JsonNode.class);
        if (result == null) throw new RestClientException("Missing response");
        return result;
    }

    public Execution begin(Ask ask,String cookie,UUID turn,long version,String trace,long seconds) {
        UUID owner = owner(cookie);
        var body = command("begin",owner,turn).put("version",version).put("seconds",seconds);
        if (ask.sessionId() != null) body.put("sessionId",ask.sessionId());
        try {
            var bytes = (ask.sessionId() + ":" + version + ":" + ask.question()).getBytes(StandardCharsets.UTF_8);
            body.put("fingerprint",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        var result = call(body,trace);
        HarnessContext saved = mapper.convertValue(result.get("memory"),HarnessContext.class);
        var initial = new HarnessContext(saved.slots(),saved.pending(),turn.toString(),budget);
        return new Execution(owner,turn,version,UUID.fromString(result.get("runId").asText()),
                SessionStore.restored(result.get("sessionId").asText(),cookie,initial),initial,trace);
    }

    public void attach(Execution e) { workers.put(e.owner + ":" + e.turn,Thread.currentThread()); }
    public void detach(Execution e) { workers.remove(e.owner + ":" + e.turn,Thread.currentThread()); }

    public void finish(Execution e,String question,Answer answer,List<?> steps) {
        boolean success = answer != null && answer.status() != Status.TEMPORARILY_UNAVAILABLE
                && answer.status() != Status.RESTRICTED;
        var body = command(success ? "commit" : "fail",e.owner,e.turn)
                .put("runId",e.run.toString()).put("version",e.version);
        if (success) {
            HarnessContext next = switch (answer.status()) {
                case ANSWERED -> (HarnessContext) e.session.context();
                case CLARIFICATION_REQUIRED -> {
                    var current = (HarnessContext) e.session.context();
                    yield current.awaitsProductChoice() ? current : e.initial.waitingForClarification();
                }
                default -> e.initial;
            };
            body.set("memory",mapper.valueToTree(next));
            var payload = body.putObject("payload").put("turnId",e.turn.toString()).put("question",question);
            payload.set("answer",mapper.valueToTree(answer));
            payload.set("progress",mapper.valueToTree(steps));
        }
        call(body,e.trace);
    }

    public ResponseEntity<?> failure(RestClientException failure, String trace) {
        int status = failure instanceof RestClientResponseException response ? response.getStatusCode().value() : 503;
        return error(status == 400 || status == 404 || status == 409 ? status : 503,trace);
    }

    private ResponseEntity<?> error(int status,String trace) {
        String message = switch (status) {
            case 404 -> "未找到该会话或执行。";
            case 409 -> "会话已更新或请求已受理，请刷新确认。";
            case 503 -> "会话服务暂不可用。";
            default -> "无法受理此操作。";
        };
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(Map.of("message",message,"requestId",trace,"code","HISTORY_" + status));
    }
}
