package io.llmmatrix.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.core.citation.EvidencePolicy;
import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import io.llmmatrix.agent.core.session.QuestionContext;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ExtractiveTest {
    @Test
    void onlyReturnsSelectedSourceAndRejectsModelProseAndInvalidIds() {
        var policy = new EvidencePolicy(new ObjectMapper(), true);
        var sources = List.of(new Evidence("chunk", "version", "title", "section", "https://example.invalid", "原文"));
        String draft = "{\"status\":\"ANSWERED\",\"evidenceIds\":[1]}";
        assertThat(policy.verifyDraft(draft, sources, "测试").answer()).endsWith("原文");
        assertThat(policy.verifyDraft(draft.replace("[1]", "[2]"), sources, "测试")).isNull();
        assertThat(policy.verifyDraft(draft.replace("[1]", "[1,1]"), sources, "测试")).isNull();
        assertThat(policy.verifyDraft(draft.replace("}", ",\"answer\":\"编造\"}"), sources, "测试")).isNull();
    }

    @Test
    void preservesSplitConstraintsWithinVerifiedVersionOnly() {
        var policy = new EvidencePolicy(new ObjectMapper(), true);
        var sources = List.of(new Evidence("a", "v", "title", "s", "https://example.invalid", "规则"),
                new Evidence("b", "v", "title", "s", "https://example.invalid", "适用条件"),
                new Evidence("c", "v2", "title", "s", "https://example.invalid", "另一版本"),
                new Evidence("d", "other", "title", "t", "https://example.invalid", "`field_x` 的条件"));
        var result = policy.verifyDraft("{\"status\":\"ANSWERED\",\"evidenceIds\":[1]}", sources, "field_x 规则");
        assertThat(result.answer()).contains("规则", "适用条件", "field_x").doesNotContain("另一版本");
        assertThat(result.citations()).hasSize(3);
    }

    @Test
    void maLocalModeKeepsOriginalExcerptsAndNumbersOnlyTheSelectedSources() {
        var policy = new EvidencePolicy(new ObjectMapper(), true, Agent.MA);
        var sources = List.of(
                new Evidence("journey", "v", "Journey", "Entry", "https://example.org/journey", "Select the entry event."),
                new Evidence("unused", "v", "Journey", "Entry", "https://example.org/journey", "Unused sibling text."),
                new Evidence("event", "v2", "Data", "Events", "https://example.org/data", "Enter the event details."));
        String draft = """
                {"status":"ANSWERED","evidenceIds":[3,1]}
                """;
        var reply = policy.verifyDraft(draft, sources, "Where do I enter event details?", true);
        assertThat(reply.answer()).startsWith("Excerpts from the documentation:")
                .contains("Enter the event details.\n\n[1]", "Select the entry event.\n\n[2]")
                .doesNotContain("Unused");
        assertThat(reply.citations()).extracting(citation -> citation.chunkId()).containsExactly("event", "journey");
    }

    @Test
    void maAnswerWithoutDeclaredIdsStillMapsVerifiedMarkers() {
        var policy = new EvidencePolicy(new ObjectMapper(), false, Agent.MA);
        var sources = List.of(
                new Evidence("a", "v", "Journey", "Entry", "https://example.org/a", "Select the entry event."),
                new Evidence("b", "v", "Journey", "Wait", "https://example.org/b", "Wait in minutes, hours or days."));
        String draft = "{\"status\":\"ANSWERED\",\"answer\":\"等待按分钟、小时或天[2]，进入条件用事件[1]。\"}";
        var reply = policy.verifyDraft(draft, sources, "How long can a journey wait?", false);
        assertThat(reply.answer()).isEqualTo("等待按分钟、小时或天[1]，进入条件用事件[2]。");
        assertThat(reply.citations()).extracting(citation -> citation.chunkId()).containsExactly("b", "a");
        assertThat(policy.verifyDraft("{\"status\":\"ANSWERED\",\"answer\":\"见[3]。\"}", sources, "问题")).isNull();
        assertThat(policy.verifyDraft("{\"status\":\"ANSWERED\",\"answer\":\"没有编号的结论。\"}", sources, "问题")).isNull();
    }

    @Test
    void maExcludesEmptyHeadingsAndImagePlaceholders() {
        var policy = new EvidencePolicy(new ObjectMapper(), true, Agent.MA);
        var good = new Evidence("3", "v", "Guide", "Setup", "https://example.org/g", "## Setup\n\nCreate a project.");
        assertThat(policy.select(List.of(
                new Evidence("1", "v", "Guide", "Setup", "https://example.org/g", "### [Setup](#setup)"),
                new Evidence("2", "v", "Guide", "Setup", "https://example.org/g", "alt text"), good)))
                .containsExactly(good);
    }

    @Test
    void rejectsUncoveredMaIntentWithoutInventingCitations() {
        var policy = new EvidencePolicy(new ObjectMapper(), true, Agent.MA);
        var sources = List.of(
                new Evidence("event", "v", "Data", "Events", "https://example.org/data", "Create the custom event."),
                new Evidence("entry", "v", "Journey", "Entry", "https://example.org/journey", "Add the entry condition."),
                new Evidence("detail", "v", "Data", "Events", "https://example.org/data2", "Fill in event details."));
        String draft = """
                {"status":"ANSWERED","evidenceIds":[1,3]}
                """;
        var reply = policy.verifyDraft(draft, sources, "自定义事件如何创建，如何新建用户旅程？", false,
                List.of(List.of(1, 3), List.of(2)));
        assertThat(reply).isNull();
        var supported = policy.verifyDraft(draft.replace("[1,3]", "[1,2]"), sources, "创建事件和旅程", false,
                List.of(List.of(1, 3), List.of(2)));
        assertThat(supported.citations()).extracting(citation -> citation.chunkId()).containsExactly("event", "entry");
    }

    @Test
    void serverIsNotTheReceivingDevice() {
        var turn = new QuestionContext(null, null, null, 10, false).resolve("服务端设置通知声音怎么做？");
        assertThat(turn.clarification()).contains("设备", "消息类型");
        assertThat(turn.next().resolve("Android").clarification()).isNull();
    }
}
