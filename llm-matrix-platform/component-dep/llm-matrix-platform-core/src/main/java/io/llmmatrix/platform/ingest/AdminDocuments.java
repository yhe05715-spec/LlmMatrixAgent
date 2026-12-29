package io.llmmatrix.platform.ingest;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public final class AdminDocuments {
    private AdminDocuments() {
    }

    public enum Status {
        PENDING, PARSING, EMBEDDING, PUBLISHING, SUCCEEDED, FAILED, SUPERSEDED
    }

    public enum State {
        INACTIVE, ACTIVE, OFFLINE
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Job(String jobId, String documentId, String versionId, Status status, String errorCode) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Document(String documentId, String title, String sourceUrl, String platform, String appliesTo,
                           State state, String activeVersionId, Job latestJob, String baseId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Detail(Document document, String rawContent) {
    }

    public record Chunk(String chunkId, String versionId, String title, String section, String sourceUrl,
                        String content, int ordinal, String embeddingText, String baseId) {
    }

    public record Page<T>(List<T> items, long total) {
    }

    public record Accepted(Job job, boolean created) {
    }
}
