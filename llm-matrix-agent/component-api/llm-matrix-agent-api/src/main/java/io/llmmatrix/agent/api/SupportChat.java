package io.llmmatrix.agent.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

public final class SupportChat {

    public static final String PATH = "/api/support/chat";
    public static final String VISITOR_COOKIE = "matrix_visitor";
    public static final String REQUEST_HEADER = "X-Request-Id";
    public static final int MAX_QUESTION_LENGTH = 2000;

    private SupportChat() {
    }

    public enum Agent {
        JPUSH, MA
    }

    public record Ask(String question, String sessionId, Agent agent) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Citation(String chunkId, String versionId, String title, String section, String sourceUrl,
                           String baseId, String baseName) {
    }

    public enum Status {
        ANSWERED, CLARIFICATION_REQUIRED, INSUFFICIENT_EVIDENCE, RESTRICTED, TEMPORARILY_UNAVAILABLE
    }

    public record Answer(String requestId, String sessionId, String answer, List<Citation> citations, Status status) {
    }

    public record Error(String code, String message, String requestId) {
    }
}
