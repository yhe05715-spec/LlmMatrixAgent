package io.llmmatrix.agent.core.client;

import java.util.List;

public interface KnowledgeClient {

    Retrieval retrieve(Query query, String traceId);

    boolean check(List<EvidenceRef> items, String traceId);

    record Query(String query, Integer topK, String platform, String appliesTo) {
    }

    enum Gate {
        PASS, INSUFFICIENT
    }

    record Retrieval(List<Evidence> items, Gate gate, String reason) {
    }

    record EvidenceRef(String chunkId, String versionId) {
    }

    record Evidence(String chunkId, String versionId, String title, String section, String sourceUrl, String content,
                    String baseId, String baseName) {
        public Evidence(String chunkId, String versionId, String title, String section, String sourceUrl, String content) {
            this(chunkId, versionId, title, section, sourceUrl, content, null, null);
        }


        public EvidenceRef reference() {
            return new EvidenceRef(chunkId, versionId);
        }
    }
}
