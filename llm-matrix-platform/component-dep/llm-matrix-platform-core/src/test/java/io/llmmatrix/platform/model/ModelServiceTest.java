package io.llmmatrix.platform.model;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ModelServiceTest {
    private static final String DIGEST = "a".repeat(64);
    private static final String OTHER_DIGEST = "b".repeat(64);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcClient jdbc = mock(JdbcClient.class);
    private final JdbcClient.StatementSpec statement = mock(JdbcClient.StatementSpec.class, RETURNS_SELF);
    private final AtomicInteger publicCalls = new AtomicInteger();
    private final AtomicReference<JsonNode> localBody = new AtomicReference<>();
    private final AtomicInteger privateCalls = new AtomicInteger();
    private final AtomicInteger embeddingCalls = new AtomicInteger();
    private final AtomicReference<String> providerDigest = new AtomicReference<>(DIGEST);
    private final AtomicReference<JsonNode> lastEmbeddingRequest = new AtomicReference<>();
    private HttpServer server;
    private ModelService models;
    private String baseUrl;

    @BeforeEach
    void setup() throws IOException {
        when(jdbc.sql(anyString())).thenReturn(statement);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> respond(exchange, 200, """
                {"models":[{"name":"qwen3-embedding:0.6b","digest":"%s"}]}
                """.formatted(providerDigest.get())));
        server.createContext("/api/embed", exchange -> {
            embeddingCalls.incrementAndGet();
            lastEmbeddingRequest.set(JSON.readTree(exchange.getRequestBody()));
            respond(exchange, 200, """
                    {"model":"qwen3-embedding:0.6b","embeddings":[[%s]],"prompt_eval_count":4}
                    """.formatted("0.0,".repeat(ModelService.DIMENSIONS - 1) + "1.0"));
        });
        server.createContext("/api/chat", exchange -> {
            privateCalls.incrementAndGet();
            localBody.set(JSON.readTree(exchange.getRequestBody()));
            respond(exchange, 200, """
                    {"model":"qwen3:4b","done":true,"done_reason":"stop",
                     "message":{"role":"assistant","content":"本地结果","thinking":""},
                     "prompt_eval_count":5,"eval_count":3}
                    """);
        });
        server.createContext("/chat/completions", exchange -> {
            publicCalls.incrementAndGet();
            respond(exchange, 200, """
                    {"id":"upstream-1","model":"deepseek-chat","created":1,
                     "choices":[{"index":0,"message":{"role":"assistant","content":"公开结果"},"finish_reason":"stop"}],
                     "usage":{"prompt_tokens":6,"completion_tokens":4,"total_tokens":10}}
                    """);
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        models = new ModelService(jdbc, baseUrl, "qwen3:4b", baseUrl, "synthetic-provider-key", "deepseek-chat",
                1000, 3000, 120000, 2, false);
        RequestContext.start("request-1", "trace-1", false);
    }

    @Test
    void ingestionHasAnIndependentReadBudget() {
        assertThatThrownBy(() -> new ModelService(jdbc, baseUrl, "qwen3:4b", baseUrl, "", "deepseek-chat",
                1000, 3000, 0, 2, false)).isInstanceOf(IllegalArgumentException.class);
        server.removeContext("/api/embed");
        server.createContext("/api/embed", exchange -> {
            try { Thread.sleep(850); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            respond(exchange, 200, """
                    {"model":"qwen3-embedding:0.6b","embeddings":[[%s]],"prompt_eval_count":4}
                    """.formatted("0.0,".repeat(ModelService.DIMENSIONS - 1) + "1.0"));
        });
        var service = new ModelService(jdbc, baseUrl, "qwen3:4b", baseUrl, "", "deepseek-chat",
                1000, 500, 5000, 2, false);
        assertThat(service.embed(List.of("document"), UUID.randomUUID(), DIGEST)).hasSize(1);
    }

    @AfterEach
    void cleanup() {
        RequestContext.clear();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void publicRouteChecksAllMessagesBeforeAnyProviderCall() {
        assertThatThrownBy(() -> models.complete("public-chat",
                List.of(new UserMessage("内部日志，请检查异常"), new UserMessage("如何按标签推送？")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
        assertThatThrownBy(() -> models.complete("private-test", List.of(new UserMessage("合成检查")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
        assertThat(publicCalls.get()).isZero();
        assertThat(privateCalls.get()).isZero();
        verifyNoInteractions(statement);
    }

    @Test
    void publicRouteRecordsUsageAndCorrelation() {
        ModelService.Completion result = models.complete("public-chat",
                List.of(new UserMessage("如何按标签推送？")), 0, 512);
        assertThat(result).isEqualTo(new ModelService.Completion("公开结果", "stop", 6, 4));
        assertThat(publicCalls.get()).isEqualTo(1);
        assertThat(privateCalls.get()).isZero();
        verify(statement).param("request", "request-1");
        verify(statement).param("trace", "trace-1");
        verify(statement).param("status", "SUCCESS");
        verify(statement).param("input", 6);
        verify(statement).param("output", 4);
        verify(statement).update();
    }

    @Test
    void explicitPublicLocalModeRequestsJsonAndKeepsThePublicPolicy() {
        var service = new ModelService(jdbc, baseUrl, "qwen3:1.7b", baseUrl, "", "deepseek-chat",
                1000, 3000, 120000, 2, true);
        service.complete("public-chat", List.of(new UserMessage("公开问题")), 0, 512);
        assertThat(localBody.get().path("format").asText()).isEqualTo("json");
        assertThat(publicCalls.get()).isZero();
        assertThatThrownBy(() -> service.complete("private-test", List.of(new UserMessage("测试")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
    }

    @Test
    void privateRouteAcceptsSyntheticSensitiveContentAndRejectsCloudAlias() {
        RequestContext.start("request-2", "trace-2", true);
        assertThatThrownBy(() -> models.complete("public-chat", List.of(new UserMessage("cloud")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
        assertThat(models.complete("private-test", List.of(new UserMessage("内部日志，合成内容")), 0, 512))
                .isEqualTo(new ModelService.Completion("本地结果", "stop", 5, 3));
        assertThat(privateCalls.get()).isEqualTo(1);
        assertThat(publicCalls.get()).isZero();
        verify(statement).param("purpose", "PRIVATE_TEST");
        assertThat(localBody.get().path("think").asBoolean(true)).isFalse();
        assertThat(localBody.get().path("options").has("think")).isFalse();
    }

    @Test
    void privateUpstreamFailureHasOneAttemptAndNeverFallsBack() {
        server.removeContext("/api/chat");
        server.createContext("/api/chat", exchange -> {
            privateCalls.incrementAndGet();
            localBody.set(JSON.readTree(exchange.getRequestBody()));
            respond(exchange, 500, "{\"detail\":\"sensitive synthetic provider response\"}");
        });
        RequestContext.start("request-2", "trace-2", true);
        assertThatThrownBy(() -> models.complete("private-test", List.of(new UserMessage("本地检查")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(503);
                    assertThat(error.getMessage()).doesNotContain("synthetic provider response");
                });
        assertThat(privateCalls.get()).isEqualTo(1);
        assertThat(publicCalls.get()).isZero();
        verify(statement).param("status", "FAILED");
    }

    @Test
    void publicUpstreamTimeoutIsRecordedWithoutRetry() {
        models = new ModelService(jdbc, baseUrl, "qwen3:4b", baseUrl, "synthetic-provider-key", "deepseek-chat",
                1000, 750, 120000, 2, false);
        server.removeContext("/chat/completions");
        server.createContext("/chat/completions", exchange -> {
            publicCalls.incrementAndGet();
            try {
                Thread.sleep(1500);
                respond(exchange, 200, "{}");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                exchange.close();
            }
        });
        assertThatThrownBy(() -> models.complete("public-chat", List.of(new UserMessage("公开问题")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(publicCalls.get()).isEqualTo(1);
        assertThat(privateCalls.get()).isZero();
        verify(statement).param("status", "TIMEOUT");
    }

    @Test
    void missingPublicCredentialKeepsPublicRouteUnavailable() {
        models = new ModelService(jdbc, baseUrl, "qwen3:4b", baseUrl, "", "deepseek-chat", 1000, 3000, 120000, 2, false);
        assertThatThrownBy(() -> models.complete("public-chat", List.of(new UserMessage("公开问题")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(publicCalls.get()).isZero();
        assertThat(privateCalls.get()).isZero();
        verifyNoInteractions(statement);
    }

    @Test
    void privateUpstreamRedirectIsNotFollowed() {
        server.removeContext("/api/chat");
        server.createContext("/api/chat", exchange -> {
            privateCalls.incrementAndGet();
            localBody.set(JSON.readTree(exchange.getRequestBody()));
            exchange.getResponseHeaders().set("Location", baseUrl + "/chat/completions");
            respond(exchange, 307, "{}");
        });
        RequestContext.start("request-2", "trace-2", true);
        assertThatThrownBy(() -> models.complete("private-test", List.of(new UserMessage("本地检查")), 0, 512))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(privateCalls.get()).isEqualTo(1);
        assertThat(publicCalls.get()).isZero();
    }

    @Test
    void embeddingUsesFullDigestAndDisablesTruncation() {
        UUID job = UUID.randomUUID();
        assertThat(models.profile()).isEqualTo(DIGEST);
        float[] vector = models.embed(List.of("如何按标签推送？"), job, DIGEST).getFirst();
        assertThat(vector).hasSize(ModelService.DIMENSIONS);
        assertThat(lastEmbeddingRequest.get().path("truncate").isBoolean()).isTrue();
        assertThat(lastEmbeddingRequest.get().path("truncate").booleanValue()).isFalse();
        verify(statement).param("job", job);
        verify(statement).param("model", "qwen3-embedding:0.6b@" + DIGEST);
        verify(statement).param("input", 4);
        assertThat(publicCalls.get()).isZero();
    }

    @Test
    void embeddingRejectsMismatchBeforeProviderCall() {
        assertThatThrownBy(() -> models.embed(List.of("query"), null, OTHER_DIGEST))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        assertThat(embeddingCalls.get()).isZero();
        verifyNoInteractions(statement);
    }

    @Test
    void embeddingRejectsModelChangeWhileCallingProvider() {
        server.removeContext("/api/embed");
        server.createContext("/api/embed", exchange -> {
            providerDigest.set(OTHER_DIGEST);
            respond(exchange, 200, """
                    {"model":"qwen3-embedding:0.6b","embeddings":[[%s]]}
                    """.formatted("0.0,".repeat(ModelService.DIMENSIONS - 1) + "1.0"));
        });
        assertThatThrownBy(() -> models.embed(List.of("query"), null, DIGEST))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(503));
        verify(statement).param("status", "SUCCESS");
    }

    @Test
    void safetyRecognizesCredentialAssignmentsAndAllowsExplicitPlaceholders() {
        assertThat(Safety.restricted("DEEPSEEK_API_KEY=synthetic-assignment")).isTrue();
        assertThat(Safety.restricted("API key: \"your_api_key\"")).isFalse();
        assertThat(Safety.restricted("tag 和 registration_id 的区别")).isFalse();
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] content = json.getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, content.length);
            exchange.getResponseBody().write(content);
        }
    }
}
