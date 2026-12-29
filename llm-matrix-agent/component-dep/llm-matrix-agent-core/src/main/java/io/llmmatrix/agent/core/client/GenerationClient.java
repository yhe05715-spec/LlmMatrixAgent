package io.llmmatrix.agent.core.client;

import java.util.List;
import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;

public interface GenerationClient {

    String generate(Input input, List<Evidence> evidence, String traceId);

    record Input(String question, String previousQuestion, String platform, String version, boolean english,
                 List<List<Integer>> evidenceGroups) {
    }
}
