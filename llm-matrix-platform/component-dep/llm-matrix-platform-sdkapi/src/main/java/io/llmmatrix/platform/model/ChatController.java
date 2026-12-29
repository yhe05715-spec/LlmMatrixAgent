package io.llmmatrix.platform.model;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.llmmatrix.platform.api.ApiException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatController {
    private static final Set<String> REQUEST_FIELDS =
            Set.of("model", "messages", "stream", "temperature", "max_tokens");
    private static final Set<String> MESSAGE_FIELDS = Set.of("role", "content");
    private static final int MAX_MESSAGES = 32;
    private static final int MAX_MESSAGE_BYTES = 64 * 1024;

    private final ModelService models;

    public ChatController(ModelService models) {
        this.models = models;
    }

    @PostMapping(value = "/v1/chat/completions", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ChatCompletion complete(@RequestBody JsonNode request) {
        requireFields(request, REQUEST_FIELDS);
        String alias = text(request, "model");
        if (!"public-chat".equals(alias) && !"private-test".equals(alias)) {
            throw invalid("模型别名无效");
        }
        if (request.has("stream") && (!request.get("stream").isBoolean() || request.get("stream").booleanValue())) {
            throw invalid("仅支持非流式请求");
        }
        List<Message> messages = messages(request.path("messages"));
        int maxTokens = maxTokens(request);
        double temperature = temperature(request);
        ModelService.Completion result = models.complete(alias, messages, temperature, maxTokens);
        TokenUsage usage = result.inputTokens() == null || result.outputTokens() == null ? null
                : new TokenUsage(result.inputTokens(), result.outputTokens(),
                        (long) result.inputTokens() + result.outputTokens());
        return new ChatCompletion("chatcmpl-" + UUID.randomUUID(), "chat.completion", Instant.now().getEpochSecond(),
                alias, List.of(new Choice(0, new Assistant("assistant", result.text()), result.finishReason())), usage);
    }

    private static List<Message> messages(JsonNode input) {
        if (!input.isArray() || input.isEmpty()) {
            throw invalid("messages 必须为非空数组");
        }
        if (input.size() > MAX_MESSAGES) {
            throw tooLarge();
        }
        List<Message> messages = new ArrayList<>(input.size());
        int bytes = 0;
        for (JsonNode entry : input) {
            requireFields(entry, MESSAGE_FIELDS);
            String content = text(entry, "content");
            if (content.length() > MAX_MESSAGE_BYTES) {
                throw tooLarge();
            }
            bytes += content.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_MESSAGE_BYTES) {
                throw tooLarge();
            }
            Message message = switch (text(entry, "role")) {
                case "user" -> new UserMessage(content);
                case "assistant" -> new AssistantMessage(content);
                case "system" -> new SystemMessage(content);
                default -> throw invalid("消息角色无效");
            };
            messages.add(message);
        }
        return messages;
    }

    private static int maxTokens(JsonNode request) {
        JsonNode value = request.path("max_tokens");
        if (value.isMissingNode()) {
            return 1024;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1 || value.intValue() > 1024) {
            throw invalid("max_tokens 必须是 1 到 1024 之间的整数");
        }
        return value.intValue();
    }

    private static double temperature(JsonNode request) {
        JsonNode value = request.path("temperature");
        if (value.isMissingNode()) {
            return 0;
        }
        if (!value.isNumber() || !Double.isFinite(value.doubleValue())
                || value.doubleValue() < 0 || value.doubleValue() > 2) {
            throw invalid("temperature 必须是 0 到 2 之间的数字");
        }
        return value.doubleValue();
    }

    private static void requireFields(JsonNode object, Set<String> allowed) {
        if (!object.isObject() || !allowed.containsAll(object.properties().stream().map(entry -> entry.getKey()).toList())) {
            throw invalid("请求包含不支持的字段或结构");
        }
    }

    private static String text(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw invalid(field + " 必须是非空字符串");
        }
        return value.textValue();
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "INVALID_REQUEST", message);
    }

    private static ApiException tooLarge() {
        return new ApiException(413, "TOO_LARGE", "聊天消息超过大小限制");
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChatCompletion(String id, String object, long created, String model, List<Choice> choices,
            TokenUsage usage) {}

    public record Choice(int index, Assistant message, @JsonProperty("finish_reason") String finishReason) {}

    public record Assistant(String role, String content) {}

    public record TokenUsage(@JsonProperty("prompt_tokens") int promptTokens,
            @JsonProperty("completion_tokens") int completionTokens,
            @JsonProperty("total_tokens") long totalTokens) {}
}
