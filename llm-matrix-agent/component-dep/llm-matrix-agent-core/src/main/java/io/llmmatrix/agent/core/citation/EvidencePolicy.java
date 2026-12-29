package io.llmmatrix.agent.core.citation;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;

import io.llmmatrix.agent.api.SupportChat.Citation;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.api.SupportChat.Status;
import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import io.llmmatrix.agent.core.client.KnowledgeClient.EvidenceRef;

public final class EvidencePolicy {

    private static final int MAX_CONTEXT_BYTES = 12_000;
    private static final int MAX_RESPONSE_LENGTH = 8_000;
    private static final Pattern CITATION_MARKER = Pattern.compile("\\[(-?[0-9]+)\\]");
    private static final Pattern MODEL_LINK = Pattern.compile(
            "(?i)\\b(?:https?\\s*[:：]|www\\.|mailto\\s*:|javascript\\s*:|data\\s*:)"
                    + "|\\]\\s*\\(|(?:^|\\R)\\s*\\[[^\\r\\n]+\\]\\s*:|</?[a-z][^>]*>");
    private static final Pattern REFERENCE_LINK = Pattern.compile("\\]\\s*\\[");
    private static final Pattern MA_REFERENCE_LINK = Pattern.compile(
            "(?<!\\[[0-9]{1,2})\\]\\s*\\[|\\]\\s*\\[(?![0-9]{1,2}\\])");

    private final ObjectReader reader;

    private final boolean extractive;
    private final Agent agent;

    public EvidencePolicy(ObjectMapper json, boolean extractive) {
        this(json, extractive, Agent.JPUSH);
    }

    public EvidencePolicy(ObjectMapper json, boolean extractive, Agent agent) {
        this.extractive = extractive;
        this.agent = agent;
        reader = json.reader()
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }

    public List<Evidence> select(List<Evidence> items) {
        List<Evidence> selected = new ArrayList<>();
        Set<EvidenceRef> seen = new HashSet<>();
        int remaining = MAX_CONTEXT_BYTES;
        for (Evidence item : items) {
            if (!usable(item) || !seen.add(item.reference())) {
                continue;
            }
            if (agent == Agent.MA && item.content().lines().map(String::strip)
                    .allMatch(line -> line.isBlank() || line.equalsIgnoreCase("alt text")
                            || line.matches("#{1,6} +.*"))) {
                continue;
            }
            int size = bytes(item.title()) + bytes(item.section()) + bytes(item.content());
            if (size <= remaining) {
                selected.add(item);
                remaining -= size;
            }
        }
        return List.copyOf(selected);
    }

    public Draft verifyDraft(String content, List<Evidence> supplied, String question) {
        return verifyDraft(content, supplied, question, false);
    }

    public Draft verifyDraft(String content, List<Evidence> supplied, String question, boolean english) {
        return verifyDraft(content, supplied, question, english, List.of());
    }

    public Draft verifyDraft(String content, List<Evidence> supplied, String question, boolean english,
                             List<List<Integer>> evidenceGroups) {
        if (content == null || content.isBlank() || content.length() > MAX_RESPONSE_LENGTH) {
            return null;
        }
        JsonNode root;
        try {
            root = reader.readTree(content);
        } catch (JsonProcessingException exception) {
            return null;
        }
        if (root == null || !root.isObject()) {
            return null;
        }
        String status = root.path("status").asText();
        if (agent == Agent.MA && root.size() == 1) {
            if ("CLARIFICATION_REQUIRED".equals(status)) {
                return new Draft(Status.CLARIFICATION_REQUIRED, null, List.of());
            }
            if ("INSUFFICIENT_EVIDENCE".equals(status)) {
                return new Draft(Status.INSUFFICIENT_EVIDENCE, null, List.of());
            }
        }
        if (!"ANSWERED".equals(status)) {
            return null;
        }
        JsonNode answer = root.path("answer");
        if (agent == Agent.MA && !extractive) {
            return answeredFromMarkers(root, answer, supplied, evidenceGroups);
        }
        if (root.size() != (extractive ? 2 : 3)) {
            return null;
        }
        JsonNode ids = root.path("evidenceIds");
        if ((!extractive && (!answer.isTextual() || answer.asText().isBlank() || containsLink(answer.asText())))
                || ids == null || !ids.isArray() || ids.isEmpty() || ids.size() > supplied.size()) {
            return null;
        }
        List<Integer> chosen = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (JsonNode id : ids) {
            int index = id.asInt();
            if (!id.isIntegralNumber() || !id.canConvertToInt()
                    || index < 1 || index > supplied.size() || !used.add(index)) {
                return null;
            }
            if (!extractive || chosen.size() < 3) {
                chosen.add(index);
            }
        }
        // An uncovered intent must fail closed. Rank alone cannot establish support.
        if (extractive && agent == Agent.MA && used.size() > 3) return null;
        List<String> passages = new ArrayList<>();
        List<Citation> citations = new ArrayList<>();
        for (int index : chosen) {
            Evidence source = supplied.get(index - 1);
            citations.add(citation(source));
            if (extractive) {
                String passage = source.content().strip();
                passages.add(agent == Agent.MA ? passage + "\n\n[" + citations.size() + "]" : passage);
            }
        }
        if (evidenceGroups.stream().anyMatch(group -> group.stream().noneMatch(chosen::contains))) {
            return null;
        }
        if (extractive && agent == Agent.JPUSH) {
            // Retain definitions and constraints split across the same verified section.
            // Also keep a complementary passage when an explicit field is otherwise absent.
            List<Evidence> selected = used.stream().map(i -> supplied.get(i - 1)).toList();
            for (int i = 0; i < supplied.size() && passages.size() < 3; i++) {
                if (used.contains(i + 1)) continue;
                Evidence candidate = supplied.get(i);
                boolean sameSection = selected.stream().anyMatch(e ->
                        e.versionId().equals(candidate.versionId()) && e.section().equals(candidate.section()));
                if (sameSection || addsField(question, candidate.content(), passages)) {
                    passages.add(candidate.content().strip());
                    citations.add(citation(candidate));
                }
            }
        }
        String text;
        if (extractive) {
            text = (english ? "Excerpts from the documentation:\n" : "文档原文摘录：\n")
                    + String.join("\n\n", passages);
        } else {
            text = answer.asText().strip();
        }
        return text == null ? null : new Draft(Status.ANSWERED, text, List.copyOf(citations));
    }

    // The public model sometimes omits the declared id list while still marking the cited passages in
    // the text. Those markers are the citations that get displayed, so they are verified directly.
    private Draft answeredFromMarkers(JsonNode root, JsonNode answer, List<Evidence> supplied,
                                      List<List<Integer>> evidenceGroups) {
        if (root.size() > 3 || !answer.isTextual() || answer.asText().isBlank()
                || containsLink(answer.asText())) {
            return null;
        }
        Set<Integer> cited = new LinkedHashSet<>();
        var marker = CITATION_MARKER.matcher(answer.asText());
        while (marker.find()) {
            String digits = marker.group(1);
            if (digits.length() > 3) {
                return null;
            }
            int index = Integer.parseInt(digits);
            if (index < 1 || index > supplied.size()) {
                return null;
            }
            cited.add(index);
        }
        if (cited.isEmpty() || evidenceGroups.stream().anyMatch(group -> group.stream().noneMatch(cited::contains))) {
            return null;
        }
        List<Citation> citations = new ArrayList<>(cited.size());
        Map<String, Integer> ordinals = new LinkedHashMap<>();
        for (int index : cited) {
            citations.add(citation(supplied.get(index - 1)));
            ordinals.put(Integer.toString(index), citations.size());
        }
        String text = mapMarkers(answer.asText().strip(), ordinals);
        return text == null ? null : new Draft(Status.ANSWERED, text, List.copyOf(citations));
    }

    private boolean containsLink(String text) {
        var referenceLinks = agent == Agent.MA ? MA_REFERENCE_LINK : REFERENCE_LINK;
        return MODEL_LINK.matcher(text).find() || referenceLinks.matcher(text).find();
    }

    private static String mapMarkers(String answer, Map<String, Integer> ordinalByEvidence) {
        var marker = CITATION_MARKER.matcher(answer);
        var seen = new HashSet<String>();
        var rendered = new StringBuilder();
        while (marker.find()) {
            String id = marker.group(1);
            Integer ordinal = ordinalByEvidence.get(id);
            if (ordinal == null) {
                return null;
            }
            seen.add(id);
            marker.appendReplacement(rendered, "[" + ordinal + "]");
        }
        marker.appendTail(rendered);
        return seen.size() == ordinalByEvidence.size() ? rendered.toString() : null;
    }

    private static final Pattern FIELD = Pattern.compile("(?<![A-Za-z0-9_.])[a-zA-Z][a-zA-Z0-9_.]{2,}(?![A-Za-z0-9_.])");

    private static boolean addsField(String question, String candidate, List<String> selected) {
        return FIELD.matcher(question).results().map(m -> "`" + m.group() + "`")
                .anyMatch(field -> candidate.contains(field) && selected.stream().noneMatch(s -> s.contains(field)));
    }

    public List<Citation> citations(List<Evidence> evidence) {
        return evidence.stream().map(EvidencePolicy::citation).toList();
    }

    private static Citation citation(Evidence item) {
        return new Citation(item.chunkId(), item.versionId(), item.title(), item.section(), item.sourceUrl(),
                item.baseId(), item.baseName());
    }

    private static boolean usable(Evidence item) {
        return item != null && hasText(item.chunkId()) && hasText(item.versionId()) && hasText(item.title())
                && hasText(item.section()) && hasText(item.content()) && validSource(item.sourceUrl());
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static boolean validSource(String url) {
        if (!hasText(url)) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public record Draft(Status status, String answer, List<Citation> citations) {
    }
}
