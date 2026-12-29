package io.llmmatrix.agent.portal;

import java.io.IOException;
import java.util.Map;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CompletableFuture;
import jakarta.servlet.http.HttpServletResponse;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import io.llmmatrix.agent.api.SupportChat;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.api.SupportChat.Answer;
import io.llmmatrix.agent.api.SupportChat.Ask;
import io.llmmatrix.agent.api.SupportChat.Error;
import io.llmmatrix.agent.api.SupportChat.Status;
import io.llmmatrix.agent.core.chat.SupportChatService;
import io.llmmatrix.agent.core.session.SessionStore;
import io.llmmatrix.agent.core.session.SessionStore.Session;
import jakarta.servlet.http.HttpServletRequest;

@RestController
public final class SupportChatController {

    private static final Logger LOGGER = LoggerFactory.getLogger(SupportChatController.class);
    private static final int MAX_BODY_BYTES = 16 * 1024;
    @org.springframework.beans.factory.annotation.Value("${AGENT_DEADLINE_SECONDS:60}")
    private long deadlineSeconds = 60;

    @org.springframework.beans.factory.annotation.Autowired
    private HarnessGateway harness;
    private final SupportChatService chat;
    private final SessionStore sessions;
    private final RequestLimits limits;
    private final VisitorRequestPolicy requestPolicy;
    private final ObjectReader json;
    private final ObjectMapper mapper;

    public SupportChatController(SupportChatService chat, SessionStore sessions, RequestLimits limits,
                                 VisitorRequestPolicy requestPolicy, ObjectMapper json) {
        this.chat = chat;
        this.sessions = sessions;
        this.limits = limits;
        this.requestPolicy = requestPolicy;
        this.mapper = json;
        this.json = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }

    // Expose a stable storage namespace, never the HttpOnly visitor credential itself.
    @PostMapping("/api/support/visitor")
    public ResponseEntity<?> visitor(HttpServletRequest request) {
        if (!requestPolicy.allowedOrigin(request)) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "请从客服页面同源访问。", RequestIds.get(request));
        }
        var visitor = requestPolicy.visitor(request);
        java.util.UUID publicId = java.util.UUID.nameUUIDFromBytes(("matrix-history:" + visitor.id())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, requestPolicy.cookie(visitor, request))
                .body(Map.of("visitorId", publicId));
    }

    @PostMapping(path = SupportChat.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> ask(HttpServletRequest request) {
        return handle(request, null);
    }

    // Negotiate errors as JSON before committing the first SSE event.
    @PostMapping(SupportChat.PATH + "/stream")
    public ResponseEntity<?> stream(HttpServletRequest request, HttpServletResponse response) {
        return handle(request, response);
    }

    private ResponseEntity<?> handle(HttpServletRequest request, HttpServletResponse stream) {
        String requestId = RequestIds.get(request);
        if (!requestPolicy.allowedOrigin(request)) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "请从客服页面同源提交问题。", requestId);
        }
        if (!isJson(request.getContentType())) {
            return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA", "请提交 application/json。", requestId);
        }

        Ask ask;
        java.util.UUID turn = null;
        long version = 0;
        try {
            if (request.getContentLengthLong() > MAX_BODY_BYTES) {
                throw new TooLarge();
            }
            byte[] input = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (input.length > MAX_BODY_BYTES) throw new TooLarge();
            var root = json.readTree(input);
            if (stream != null && root instanceof com.fasterxml.jackson.databind.node.ObjectNode object && root.has("turnId")) {
                if (!"ma".equals(root.path("agent").asText()) || !root.path("version").isIntegralNumber()
                        || !root.path("version").canConvertToLong() || root.path("version").asLong() < 0)
                    throw new IllegalArgumentException();
                turn = java.util.UUID.fromString(object.remove("turnId").asText());
                version = object.remove("version").asLong();
            }
            ask = parse(root);
        } catch (TooLarge exception) {
            return error(HttpStatus.PAYLOAD_TOO_LARGE, "TOO_LARGE", "问题最多 2000 字符，请缩短后再提交。", requestId);
        } catch (IllegalArgumentException | IOException exception) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请提供有效的问题、客服入口和可选的会话 ID。", requestId);
        }

        var visitor = requestPolicy.visitor(request);
        Integer retryAfter = limits.acquire(ask.agent(), visitor.id(), requestPolicy.address(request));
        if (retryAfter != null) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.RETRY_AFTER, retryAfter.toString())
                    .body(new Error("RATE_LIMITED", "请求过于频繁，请稍后再试。", requestId));
        }

        if (turn != null) {
            if (visitor.created()) {
                limits.release();
                return error(HttpStatus.FORBIDDEN,"FORBIDDEN","请先初始化访客身份。",requestId);
            }
            if (!SupportChatService.allowHistory(ask.question())) {
                limits.release();
                stream.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
                stream.setCharacterEncoding("UTF-8");
                stream.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
                var safe = new Answer(requestId,null,"请使用公开产品问题，移除敏感信息后再试。",List.of(),Status.RESTRICTED);
                try {
                    event(stream,"delta",Map.of("text",safe.answer()));
                    event(stream,"done",safe);
                } catch (IOException ignored) { }
                return null;
            }
            HarnessGateway.Execution execution;
            try {
                execution = harness.begin(ask,visitor.id(),turn,version,requestId,deadlineSeconds);
            } catch (org.springframework.web.client.RestClientException exception) {
                limits.release();
                return harness.failure(exception,requestId);
            } catch (RuntimeException failure) {
                limits.release();
                throw failure;
            }
            streamTurn(ask,execution.session(),requestId,stream,System.nanoTime(),execution);
            return null;
        }

        Session session;
        try {
            session = sessions.acquire(ask.sessionId(), visitor.id(), ask.agent());
        } catch (SessionStore.MissingSession exception) {
            limits.release();
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "会话已失效，请开始新会话。", requestId);
        } catch (SessionStore.BusySession exception) {
            limits.release();
            return error(HttpStatus.CONFLICT, "STATE_CONFLICT", "当前会话正在处理请求，请稍后再试。", requestId);
        }

        long started = System.nanoTime();
        if (stream != null) {
            if (visitor.created()) stream.setHeader(HttpHeaders.SET_COOKIE, requestPolicy.cookie(visitor, request));
            streamTurn(ask, session, requestId, stream, started,null);
            return null;
        }
        Answer reply = runTurn(ask.question(), session, requestId);
        LOGGER.info("Support turn traceId={} agent={} status={} elapsedMs={}", requestId, ask.agent(), reply.status(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        var response = ResponseEntity.status(reply.status() == Status.TEMPORARILY_UNAVAILABLE ? 503 : 200);
        if (visitor.created()) {
            response.header(HttpHeaders.SET_COOKIE, requestPolicy.cookie(visitor, request));
        }
        return response.body(reply);
    }

    private record Hit(String baseName, String section) {}
    private record Step(String stage, String message, long elapsedMs, String query, List<Hit> hits) {}

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private void event(HttpServletResponse response, String name, Object data) throws IOException {
        var out = response.getOutputStream();
        out.print("event: " + name + "\ndata: ");
        out.write(mapper.writeValueAsBytes(data));
        out.print("\n\n");
        out.flush();
    }

    private void streamTurn(Ask ask, Session session, String id, HttpServletResponse response, long start, HarnessGateway.Execution execution) {
        response.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        // Only this servlet thread writes to the socket. A slow/disconnected reader cannot
        // hold a session lock beyond the model turn. The queue contains bounded stage metadata.
        var queue = new LinkedBlockingQueue<Object>(64);
        var stages = new java.util.ArrayList<Step>();
        SupportChatService.Progress progress = (stage, message, query, hits) -> {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            if (execution != null) stages.add(new Step(stage,message,elapsed(start),null,List.of()));
            queue.add(new Step(stage, message, elapsed(start), query,
                    hits.stream().map(h -> new Hit(h.baseName(), h.section())).toList()));
        };
        var worker = Thread.startVirtualThread(() -> {
            Object terminal;
            try {
                if (execution != null) {
                    harness.attach(execution);
                    var resolved = SupportChatService.resolveTurn(session,ask.question());
                    String summary = resolved.clarification() != null ? resolved.clarification()
                            : resolved.previousQuestion() == null ? "未引入历史原文。" : "已选用相关主题与有效条件。";
                    progress.step("plan",summary);
                    LOGGER.info("trace={} run={} turn={} version={} contextSources={} budget={} estimatedBytes={}",
                            id,execution.run(),execution.turn(),execution.version(),
                            ((io.llmmatrix.agent.core.session.HarnessContext)resolved.next()).slots().values().stream()
                                    .map(io.llmmatrix.agent.core.session.HarnessContext.Slot::source)
                                    .filter(source -> !execution.turn().toString().equals(source)).distinct().toList(),
                            execution.initial().budget(),resolved.query().getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
                }
                Answer answer = chat.answer(ask.question(), session, id, progress);
                if (execution != null) {
                    stages.add(new Step("complete","本轮处理结束。",elapsed(start),null,List.of()));
                    harness.finish(execution,ask.question(),answer,stages);
                }
                terminal = answer;
            } catch (RuntimeException failure) {
                if (execution != null) {
                    try { harness.finish(execution,ask.question(),null,stages); }
                    catch (RuntimeException ignored) { /* cancelled, committed, or deadline cleanup */ }
                }
                LOGGER.warn("Stream failed traceId={} type={}", id, failure.getClass().getSimpleName());
                terminal = new Error("UNAVAILABLE", "暂时无法完成回答，请稍后重试。", id);
            } finally {
                if (execution == null) sessions.release(session);
                else harness.detach(execution);
                limits.release();
            }
            queue.add(terminal);
        });
        if (execution != null) {
            Thread.startVirtualThread(() -> {
                try {
                    worker.join(java.time.Duration.ofSeconds(deadlineSeconds));
                    if (worker.isAlive()) worker.interrupt();
                } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            });
        }
        try {
            event(response, "progress", new Step("accepted", "已接收问题，正在检查会话与请求范围。", 0, null, List.of()));
            long budget = TimeUnit.SECONDS.toMillis(deadlineSeconds);
            while (true) {
                long left = budget - elapsed(start);
                if (left <= 0) {
                    event(response, "error", new Error("TIMEOUT", "本次回答超时，请稍后重试。", id));
                    return;
                }
                Object item = queue.poll(Math.min(left, 8000), TimeUnit.MILLISECONDS);
                if (item == null) {
                    response.getOutputStream().print(": keep-alive\n\n");
                    response.flushBuffer();
                } else if (item instanceof Step step) {
                    event(response, "progress", step);
                } else if (item instanceof Answer answer) {
                    if (answer.status() == Status.TEMPORARILY_UNAVAILABLE) {
                        event(response, "error", new Error("UNAVAILABLE", answer.answer(), id));
                        return;
                    }
                    if (answer.status() != Status.ANSWERED) {
                        event(response, "progress", new Step("decline", switch (answer.status()) {
                            case CLARIFICATION_REQUIRED -> "需要更多信息才能确定适用条件。";
                            case RESTRICTED -> "请求包含受限内容。";
                            default -> "未形成足够依据或超出公开资料范围。";
                        }, elapsed(start), null, List.of()));
                    }
                    // Do not stream the provider's untrusted JSON or partial, unverified claims.
                    String text = answer.answer();
                    for (int at = 0; at < text.length();) {
                        int end = Math.min(at + 48, text.length());
                        if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                        event(response, "delta", Map.of("text", text.substring(at, end)));
                        at = end;
                    }
                    event(response, "progress", new Step("complete", "已完成本轮处理。", elapsed(start), null, List.of()));
                    if (execution == null) event(response,"done",answer);
                    else {
                        com.fasterxml.jackson.databind.node.ObjectNode done = mapper.valueToTree(answer);
                        event(response,"done",done.put("turnId",execution.turn().toString()).put("version",execution.version()+1));
                    }
                    return;
                } else {
                    event(response, "error", item);
                    return;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException disconnected) {
            LOGGER.debug("Stream disconnected traceId={}", id);
        } finally {
            if (execution == null && worker.isAlive()) worker.interrupt();
        }
    }

    private Answer runTurn(String question, Session session, String requestId) {
        var result = new CompletableFuture<Answer>();
        Thread worker = Thread.startVirtualThread(() -> {
            try {
                Answer answer;
                try {
                    answer = chat.answer(question, session, requestId);
                } finally {
                    sessions.release(session);
                    limits.release();
                }
                result.complete(answer);
            } catch (Exception exception) {
                result.completeExceptionally(exception);
            }
        });
        try {
            return result.get(deadlineSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException exception) {
            worker.interrupt();
            LOGGER.warn("Support turn deadline exceeded traceId={}", requestId);
        } catch (InterruptedException exception) {
            worker.interrupt();
            Thread.currentThread().interrupt();
        } catch (ExecutionException exception) {
            LOGGER.error("Support turn failed traceId={} type={}", requestId,
                    exception.getCause().getClass().getSimpleName());
        }
        return SupportChatService.unavailable(requestId, session, question);
    }

    private Ask parse(JsonNode root) {
        if (root == null || !root.isObject() || !root.path("question").isTextual()) {
            throw new IllegalArgumentException();
        }
        JsonNode session = root.get("sessionId");
        JsonNode agent = root.get("agent");
        if (root.size() != 1 + (session == null ? 0 : 1) + (agent == null ? 0 : 1)
                || (session != null && (!session.isTextual()
                || session.asText().isBlank() || session.asText().length() > 128))) {
            throw new IllegalArgumentException();
        }
        String question = root.path("question").asText();
        if (question.length() > SupportChat.MAX_QUESTION_LENGTH) {
            throw new TooLarge();
        }
        if (question.isBlank()) {
            throw new IllegalArgumentException();
        }
        Agent selected = agent == null ? Agent.JPUSH : switch (agent.asText()) {
            case "jpush" -> Agent.JPUSH;
            case "ma" -> Agent.MA;
            default -> throw new IllegalArgumentException();
        };
        return new Ask(question.strip(), session == null ? null : session.asText(), selected);
    }

    private static boolean isJson(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            MediaType mediaType = MediaType.parseMediaType(contentType);
            return MediaType.APPLICATION_JSON.equalsTypeAndSubtype(mediaType);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static ResponseEntity<Error> error(HttpStatus status, String code, String message, String requestId) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new Error(code, message, requestId));
    }

    private static final class TooLarge extends RuntimeException {
    }
}
