package io.llmmatrix.agent.core.client;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonInclude;

public final class HttpKnowledgeClient implements KnowledgeClient {

    private final RestClient http;

    public HttpKnowledgeClient(RestClient http) {
        this.http = http;
    }

    @Override
    public Retrieval retrieve(Query query, String traceId) {
        Retrieval result = post("/api/v1/retrievals",
                new RetrievalRequest(query.query(), query.topK(), query.platform(), query.appliesTo()),
                traceId, Retrieval.class);
        if (result.items() == null || result.items().size() > query.topK() || result.gate() == null
                || result.reason() == null || result.reason().isBlank()) {
            throw new UpstreamUnavailable("retrieval");
        }
        return result;
    }

    @Override
    public boolean check(List<EvidenceRef> items, String traceId) {
        Checked response = post("/api/v1/evidence/check", new Check(items), traceId, Checked.class);
        if (response.valid() == null) {
            throw new UpstreamUnavailable("evidence-check");
        }
        return response.valid();
    }

    private <T> T post(String path, Object request, String traceId, Class<T> type) {
        try {
            T result = http.post().uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Trace-Id", traceId)
                    .body(request)
                    .retrieve().body(type);
            if (result != null) {
                return result;
            }
        } catch (RestClientException exception) {
            // Upstream HTTP diagnostics may include the original input or response.
        }
        throw new UpstreamUnavailable(path);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record RetrievalRequest(String query, Integer topK, String platform, String appliesTo) {
    }

    private record Check(List<EvidenceRef> items) {
    }

    private record Checked(Boolean valid) {
    }
}
