package io.llmmatrix.platform.model;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.ollama.management.ModelManagementOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestClient;

@Service
public class ModelService {
    public static final int DIMENSIONS = 1024;
    private static final String EMBEDDING_MODEL = "qwen3-embedding:0.6b";
    private static final Pattern DIGEST = Pattern.compile("(?:sha256:)?[0-9a-f]{64}");

    private static final ResponseErrorHandler PROVIDER_ERRORS = new ResponseErrorHandler() {
        @Override
        public boolean hasError(ClientHttpResponse response) throws IOException {
            return !response.getStatusCode().is2xxSuccessful();
        }

        @Override
        public void handleError(URI url, HttpMethod method, ClientHttpResponse response) {
            throw unavailable();
        }
    };

    private final JdbcClient jdbc;
    private final OllamaApi ollama;
    private final EmbeddingModel embeddings;
    private final EmbeddingModel ingestionEmbeddings;
    private final long ingestionTimeoutNanos;
    private final ChatModel privateChat;
    private final ChatModel publicChat;
    private final boolean publicLocal;
    private final String privateModel;
    private final String publicModel;
    private final Semaphore permits;
    private final long readTimeoutNanos;

    public ModelService(JdbcClient jdbc,
            @Value("${OLLAMA_URL:http://127.0.0.1:11434}") String ollamaUrl,
            @Value("${OLLAMA_PRIVATE_MODEL:qwen3:4b}") String privateModel,
            @Value("${DEEPSEEK_BASE_URL:https://api.deepseek.com}") String deepSeekUrl,
            @Value("${DEEPSEEK_API_KEY:}") String deepSeekKey,
            @Value("${DEEPSEEK_MODEL:deepseek-flash}") String publicModel,
            @Value("${MODEL_CONNECT_TIMEOUT_MS:2000}") int connectTimeoutMs,
            @Value("${MODEL_READ_TIMEOUT_MS:20000}") int readTimeoutMs,
            @Value("${INGEST_EMBED_TIMEOUT_MS:120000}") int ingestionTimeoutMs,
            @Value("${MODEL_MAX_CONCURRENT_CALLS:4}") int maxConcurrentCalls,
            @Value("${MATRIX_PUBLIC_LOCAL:false}") boolean publicLocal) {
        this.publicLocal = publicLocal;
        if (connectTimeoutMs <= 0 || readTimeoutMs <= 0 || ingestionTimeoutMs <= 0 || maxConcurrentCalls <= 0) {
            throw new IllegalArgumentException("模型超时与并发上限必须为正数");
        }
        this.jdbc = jdbc;
        this.privateModel = privateModel;
        this.publicModel = publicModel;
        this.permits = new Semaphore(maxConcurrentCalls);
        this.readTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(readTimeoutMs);
        this.ollama = OllamaApi.builder()
                .baseUrl(providerUrl(ollamaUrl))
                .restClientBuilder(restClient(connectTimeoutMs, readTimeoutMs, true))
                .responseErrorHandler(PROVIDER_ERRORS)
                .build();
        this.embeddings = embeddingClient(ollama);
        this.ingestionTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(ingestionTimeoutMs);
        this.ingestionEmbeddings = embeddingClient(OllamaApi.builder()
                .baseUrl(providerUrl(ollamaUrl))
                .restClientBuilder(restClient(connectTimeoutMs, ingestionTimeoutMs, true))
                .responseErrorHandler(PROVIDER_ERRORS).build());
        String localAlias = privateModel.toLowerCase(Locale.ROOT);
        if (privateModel.isBlank() || localAlias.endsWith("-cloud") || localAlias.endsWith(":cloud")) {
            throw new IllegalArgumentException("OLLAMA_PRIVATE_MODEL 必须指定已安装的本地模型");
        }
        this.privateChat = OllamaChatModel.builder()
                .ollamaApi(ollama)
                .defaultOptions(OllamaChatOptions.builder().model(privateModel)
                        .disableThinking().internalToolExecutionEnabled(false).build())
                .toolExecutionEligibilityPredicate((options, response) -> false)
                .modelManagementOptions(ModelManagementOptions.defaults())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .build();
        this.publicChat = publicLocal ? privateChat : deepSeekKey.isBlank() ? null : DeepSeekChatModel.builder()
                .deepSeekApi(DeepSeekApi.builder().baseUrl(providerUrl(deepSeekUrl)).apiKey(deepSeekKey)
                        .restClientBuilder(restClient(connectTimeoutMs, readTimeoutMs, false))
                        .responseErrorHandler(PROVIDER_ERRORS).build())
                .defaultOptions(DeepSeekChatOptions.builder().model(publicModel)
                        .internalToolExecutionEnabled(false).build())
                .toolExecutionEligibilityPredicate((options, response) -> false)
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .build();
    }

    private static EmbeddingModel embeddingClient(OllamaApi ollama) {
        return OllamaEmbeddingModel.builder()
                .ollamaApi(ollama)
                .defaultOptions(OllamaEmbeddingOptions.builder().model(EMBEDDING_MODEL).truncate(false).build())
                .modelManagementOptions(ModelManagementOptions.defaults())
                .build();
    }

    public String profile() {
        return withPermit(this::loadProfile);
    }

    public List<float[]> embed(List<String> texts, UUID jobId) {
        return embed(texts, jobId, null);
    }

    public List<float[]> embed(List<String> texts, UUID jobId, String expectedProfile) {
        if (texts == null || texts.isEmpty() || texts.stream().anyMatch(text -> text == null || text.isBlank())) {
            throw new ApiException(400, "INVALID_REQUEST", "向量化文本不能为空");
        }
        return withPermit(() -> {
            String before = loadProfile();
            if (expectedProfile != null && !expectedProfile.equals(before)) {
                throw unavailable();
            }
            String purpose = jobId == null ? "QUERY_EMBEDDING" : "INGEST_EMBEDDING";
            List<float[]> vectors = invoke(jobId, purpose, EMBEDDING_MODEL + "@" + before, () -> {
                EmbeddingResponse result = (jobId == null ? embeddings : ingestionEmbeddings).call(new EmbeddingRequest(texts, null));
                List<float[]> output = result.getResults().stream()
                        .map(embedding -> embedding.getOutput()).toList();
                if (!EMBEDDING_MODEL.equals(result.getMetadata().getModel())
                        || output.size() != texts.size() || output.stream().anyMatch(vector -> !valid(vector))) {
                    throw unavailable();
                }
                return new ModelResult<>(output, positive(result.getMetadata().getUsage().getPromptTokens()), null);
            });
            if (!before.equals(loadProfile())) {
                throw unavailable();
            }
            return vectors;
        });
    }

    public Completion complete(String alias, List<Message> messages, double temperature, int maxTokens) {
        Caller caller = RequestContext.caller();
        boolean local = caller == Caller.PRIVATE_TEST;
        String allowedAlias = local ? "private-test" : "public-chat";
        if ((!local && !caller.publicApplication()) || !allowedAlias.equals(alias)) {
            throw new ApiException(403, "FORBIDDEN", "应用无权使用此模型");
        }
        if (!local && Safety.restricted(String.join("\n", messages.stream().map(Message::getText).toList()))) {
            throw new ApiException(403, "FORBIDDEN", "请求含有受限内容");
        }
        ChatModel model = local ? privateChat : publicChat;
        if (model == null) {
            throw unavailable();
        }
        boolean useOllama = local || publicLocal;
        ChatOptions options = useOllama
                ? OllamaChatOptions.builder().temperature(temperature).numPredict(maxTokens)
                    .format(local ? null : "json").build()
                : DeepSeekChatOptions.builder().temperature(temperature).maxTokens(maxTokens).build();
        String modelId = useOllama ? privateModel : publicModel;
        String purpose = local ? "PRIVATE_TEST" : "PUBLIC_CHAT";
        return withPermit(() -> invoke(null, purpose, modelId, () -> {
            ChatResponse response = model.call(new Prompt(messages, options));
            Generation generation = response.getResult();
            if (generation == null || generation.getOutput().hasToolCalls()
                    || generation.getOutput().getText() == null || generation.getOutput().getText().isBlank()) {
                throw unavailable();
            }
            String finishReason = generation.getMetadata().getFinishReason();
            if (finishReason == null || finishReason.isBlank()) {
                finishReason = "stop";
            }
            Usage usage = response.getMetadata().getUsage();
            // Ollama's adapter reports zero when a token count was absent.
            Integer input = usage instanceof EmptyUsage ? null
                    : useOllama ? positive(usage.getPromptTokens()) : nonnegative(usage.getPromptTokens());
            Integer output = usage instanceof EmptyUsage ? null
                    : useOllama ? positive(usage.getCompletionTokens()) : nonnegative(usage.getCompletionTokens());
            return new ModelResult<>(new Completion(generation.getOutput().getText(),
                    finishReason.toLowerCase(Locale.ROOT), input, output), input, output);
        }));
    }

    private String loadProfile() {
        try {
            List<OllamaApi.Model> models = ollama.listModels().models();
            List<String> matches = models.stream()
                    .filter(model -> EMBEDDING_MODEL.equals(model.name()) || EMBEDDING_MODEL.equals(model.model()))
                    .map(OllamaApi.Model::digest)
                    .filter(Objects::nonNull)
                    .filter(digest -> DIGEST.matcher(digest).matches())
                    .distinct()
                    .toList();
            if (matches.size() == 1) {
                return matches.getFirst();
            }
        } catch (RuntimeException ignored) {
            // Provider exceptions may include response bodies. Return a fixed diagnostic.
        }
        throw unavailable();
    }

    private <T> T withPermit(Supplier<T> action) {
        if (!permits.tryAcquire()) {
            throw new ApiException(429, "RATE_LIMITED", "模型调用并发已满");
        }
        try {
            return action.get();
        } finally {
            permits.release();
        }
    }

    private <T> T invoke(UUID jobId, String purpose, String model, Supplier<ModelResult<T>> action) {
        long started = System.nanoTime();
        ModelResult<T> result;
        try {
            result = action.get();
        } catch (RuntimeException failure) {
            record(jobId, purpose, model, timedOut(failure, started, jobId == null ? readTimeoutNanos : ingestionTimeoutNanos) ? "TIMEOUT" : "FAILED", started, null, null);
            throw unavailable();
        }
        record(jobId, purpose, model, "SUCCESS", started, result.inputTokens(), result.outputTokens());
        return result.value();
    }

    private void record(UUID jobId, String purpose, String model, String status, long started,
            Integer inputTokens, Integer outputTokens) {
        String requestId = RequestContext.requestId();
        String traceId = RequestContext.traceId();
        String app = jobId != null ? "ingestion" : RequestContext.applicationCode();
        jdbc.sql("""
                INSERT INTO model_call_log
                    (id, request_id, trace_id, job_id, app, purpose, model, status, latency_ms,
                     input_tokens, output_tokens)
                VALUES (:id, :request, :trace, :job, :app, :purpose, :model, :status, :latency,
                        :input, :output)
                """)
                .param("id", UUID.randomUUID())
                .param("request", requestId)
                .param("trace", traceId)
                .param("job", jobId)
                .param("app", app)
                .param("purpose", purpose)
                .param("model", model)
                .param("status", status)
                .param("latency", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
                .param("input", inputTokens)
                .param("output", outputTokens)
                .update();
    }

    private static boolean valid(float[] vector) {
        if (vector == null || vector.length != DIMENSIONS) {
            return false;
        }
        boolean nonzero = false;
        for (float coordinate : vector) {
            if (!Float.isFinite(coordinate)) {
                return false;
            }
            nonzero |= coordinate != 0;
        }
        return nonzero;
    }

    private static boolean timedOut(Throwable failure, long started, long timeoutNanos) {
        boolean expired = System.nanoTime() - started >= timeoutNanos;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException
                    || (expired && cause instanceof IOException)) {
                return true;
            }
        }
        return false;
    }

    private static Integer nonnegative(Integer count) {
        return count != null && count >= 0 ? count : null;
    }

    private static Integer positive(Integer count) {
        return count != null && count > 0 ? count : null;
    }

    private static ApiException unavailable() {
        return new ApiException(503, "UNAVAILABLE", "模型服务暂不可用");
    }

    private static String providerUrl(String url) {
        URI uri = URI.create(url);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("模型服务地址必须是有效的 HTTP(S) 地址");
        }
        return url;
    }

    private static RestClient.Builder restClient(int connectTimeoutMs, int readTimeoutMs, boolean direct) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER);
        if (direct) {
            builder.proxy(ProxySelector.of(null));
        }
        var factory = new JdkClientHttpRequestFactory(builder.build());
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        var client = RestClient.builder().requestFactory(factory);
        if (direct) {
            // Ollama expects think at the root. Spring AI 1.1.8 may also put it in options.
            var json = new com.fasterxml.jackson.databind.ObjectMapper();
            client.requestInterceptor((request, body, execution) -> {
                if (!request.getURI().getPath().endsWith("/api/chat")) {
                    return execution.execute(request, body);
                }
                var payload = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(body);
                if (payload.get("options") instanceof com.fasterxml.jackson.databind.node.ObjectNode options) {
                    options.remove("think");
                }
                payload.put("think", false);
                byte[] encoded = json.writeValueAsBytes(payload);
                request.getHeaders().setContentLength(encoded.length);
                return execution.execute(request, encoded);
            });
        }
        return client;
    }

    private record ModelResult<T>(T value, Integer inputTokens, Integer outputTokens) {}

    public record Completion(String text, String finishReason, Integer inputTokens, Integer outputTokens) {}
}
