package io.llmmatrix.platform.model;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ApplicationModelUsageTest {
    @Test
    void metersOneRowPerMaEmbeddingAndGenerationUnderTheCredentialIdentity() throws Exception {
        String digest = "a".repeat(64);
        var embeddingCalls = new AtomicInteger();
        var chatCalls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/tags", exchange -> respond(exchange, """
                {"models":[{"name":"qwen3-embedding:0.6b","digest":"%s"}]}
                """.formatted(digest)));
        server.createContext("/api/embed", exchange -> {
            embeddingCalls.incrementAndGet();
            respond(exchange, """
                    {"model":"qwen3-embedding:0.6b","embeddings":[[%s]],"prompt_eval_count":4}
                    """.formatted("0.0,".repeat(ModelService.DIMENSIONS - 1) + "1.0"));
        });
        server.createContext("/chat/completions", exchange -> {
            chatCalls.incrementAndGet();
            respond(exchange, """
                    {"id":"upstream","model":"deepseek-test","created":1,
                     "choices":[{"index":0,"message":{"role":"assistant","content":"MA answer"},"finish_reason":"stop"}],
                     "usage":{"prompt_tokens":6,"completion_tokens":3,"total_tokens":9}}
                    """);
        });
        server.start();
        var jdbc = mock(JdbcClient.class);
        var record = mock(JdbcClient.StatementSpec.class, RETURNS_SELF);
        when(jdbc.sql(anyString())).thenReturn(record);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var models = new ModelService(jdbc, url, "qwen3:4b", url, "synthetic-provider-key", "deepseek-test",
                    1000, 3000, 120000, 2, false);
            RequestContext.start("ma-retrieval", "ma-trace", Caller.ENGAGELAB_MA);
            assertThat(models.embed(List.of("How do I configure a journey?"), null, digest)).hasSize(1);
            RequestContext.start("ma-generation", "ma-trace", Caller.ENGAGELAB_MA);
            assertThat(models.complete("public-chat", List.of(new UserMessage("Describe journey setup.")), 0, 32).text())
                    .isEqualTo("MA answer");
            assertThat(embeddingCalls.get()).isOne();
            assertThat(chatCalls.get()).isOne();
            verify(record, times(2)).param("app", "engagelab-ma");
            verify(record, times(2)).param("trace", "ma-trace");
            verify(record, times(2)).param("status", "SUCCESS");
            verify(record, times(2)).update();
            verify(record).param("request", "ma-retrieval");
            verify(record).param("request", "ma-generation");
            verify(record).param("purpose", "QUERY_EMBEDDING");
            verify(record).param("purpose", "PUBLIC_CHAT");
            verify(record).param("input", 4);
            verify(record).param("input", 6);
            verify(record).param("output", 3);
            verify(record, never()).param("app", "jpush-support");
        } finally {
            RequestContext.clear();
            server.stop(0);
        }
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
