package io.llmmatrix.agent.core.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import io.llmmatrix.agent.api.SupportChat.Agent;

public final class SpringAiGenerationClient implements GenerationClient {

    private final ChatClient chat;
    private final ObjectMapper json;
    private final SystemMessage instructions;
    private final Agent agent;

    public SpringAiGenerationClient(ChatClient chat, ObjectMapper json, Agent agent, boolean extractive) {
        String promptFile = switch (agent) {
            case JPUSH -> extractive ? "jpush-select-v2.txt" : "jpush-support-v1.txt";
            case MA -> extractive ? "ma-select-v1.txt" : "ma-support-v1.txt";
        };
        instructions = new SystemMessage(new ClassPathResource("prompts/" + promptFile));
        this.chat = chat;
        this.json = json;
        this.agent = agent;
    }

    @Override
    public String generate(Input turn, List<Evidence> evidence, String traceId) {
        List<Passage> passages = new ArrayList<>(evidence.size());
        for (int index = 0; index < evidence.size(); index++) {
            Evidence item = evidence.get(index);
            passages.add(new Passage(index + 1, item.title(), item.section(), item.content()));
        }
        String input;
        try {
            Object payload = agent == Agent.MA
                    ? new MaInput(turn.question(), turn.previousQuestion(), turn.english() ? "English" : "Chinese",
                            passages, turn.evidenceGroups())
                    : new JpushInput(turn.question(), turn.platform(), turn.version(), passages);
            input = json.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode the support prompt");
        }
        var user = new PromptTemplate("{input}").createMessage(Map.of("input", input));
        var options = OpenAiChatOptions.builder()
                .model("public-chat")
                .temperature(0.0)
                .maxTokens(1024)
                .internalToolExecutionEnabled(false)
                .httpHeaders(Map.of("X-Trace-Id", traceId))
                .build();
        try {
            return chat.prompt(new Prompt(List.of(instructions, user), options)).call().content();
        } catch (PlatformErrors.RestrictedRequest | UpstreamUnavailable exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new UpstreamUnavailable("generation");
        }
    }

    private record JpushInput(String question, String platform, String version, List<Passage> evidence) {
    }

    private record MaInput(String question, String previousQuestion, String language, List<Passage> evidence,
                           List<List<Integer>> evidenceGroups) {
    }

    private record Passage(int id, String title, String section, String content) {
    }
}
