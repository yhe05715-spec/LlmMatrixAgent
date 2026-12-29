package io.llmmatrix.agent.core.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.api.SupportChat.Citation;
import io.llmmatrix.agent.api.SupportChat.Status;
import io.llmmatrix.agent.core.citation.EvidencePolicy;
import io.llmmatrix.agent.core.client.KnowledgeClient;
import io.llmmatrix.agent.core.client.KnowledgeClient.*;
import io.llmmatrix.agent.core.session.HarnessContext;
import io.llmmatrix.agent.core.session.SessionStore;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class MaJourney008Test {
    private static final String CREATE = "创建旅程 > 1. 创建用户旅程 > ";
    private static final String SECOND = "步骤二：向工作流程中添加组件";
    private static final String FIRST = "步骤一：创建新的旅程";
    private static final String WRONG = "创建旅程 > 3. 发布用户旅程 > 步骤二：最终审核并启动";
    private static final String SOURCE = "https://www.engagelab.com/zh_CN/docs/marketing-automation/Create-User-Journeys";

    private final List<Query> queries = new ArrayList<>();
    private List<Evidence> hits = List.of(item("body", CREATE + SECOND, "开始组件、消息组件与结束组件。"));
    private int generationCount;
    private boolean active = true;
    private final KnowledgeClient knowledge = new KnowledgeClient() {
        @Override public Retrieval retrieve(Query query, String trace) {
            queries.add(query);
            return new Retrieval(hits, Gate.PASS, "test");
        }
        @Override public boolean check(List<EvidenceRef> items, String trace) { return active; }
    };
    private final SupportChatService service = new SupportChatService(Map.of(Agent.MA, new SupportChatService.Clients(
            knowledge, (input, items, trace) -> {
                generationCount++;
                return "{\"status\":\"ANSWERED\",\"answer\":\"操作步骤见文档。[1]\",\"evidenceIds\":[1]}";
            }, new EvidencePolicy(new ObjectMapper(), false, Agent.MA))));

    @Test void restoresProcedureAndUsesOnlyCreationStepBody() throws Exception {
        var context = empty().resolve("如何创建一个自动化旅程？").next();
        var mapper = new ObjectMapper();
        var restored = mapper.readValue(mapper.writeValueAsBytes(context), HarnessContext.class);
        var first = withTurn(restored, "first").resolve("第一步怎么做");
        assertThat(first.clarification()).isNull();
        var second = withTurn((HarnessContext) first.next(), "second");
        hits = List.of(item("publish", WRONG, "复核后启动旅程。"),
                item("heading", CREATE + SECOND, "### 步骤二：向工作流程中添加组件"),
                item("first", CREATE + FIRST, "进入旅程菜单。"), hits.getFirst());

        var answer = service.answer("第二步怎么做", session(second), "t");
        assertThat(queries).singleElement().satisfies(q -> {
            assertThat(q.query()).contains("创建用户旅程", "步骤二", "添加组件");
            assertThat(q.topK()).isEqualTo(10);
        });
        assertThat(answer.status()).isEqualTo(Status.ANSWERED);
        assertThat(answer.citations()).extracting(Citation::chunkId).containsExactly("body");
    }

    @Test void directOrdinalWorksWithoutHistoryAndBareOrdinalAsksWhichProcedure() {
        assertThat(service.answer("第二步怎么做", session(empty()), "t").status()).isEqualTo(Status.CLARIFICATION_REQUIRED);
        assertThat(queries).isEmpty();
        assertThat(service.answer("创建旅程第2步怎么做", session(empty()), "t").status()).isEqualTo(Status.ANSWERED);
    }

    @Test void headingWrongPhaseAndRevokedBodyCannotGenerate() {
        var body = hits.getFirst();
        hits = List.of(item("publish", WRONG, "进行审核并启动。"), item("heading", CREATE + SECOND, "### 标题"));
        assertThat(service.answer("创建旅程第二步怎么做", session(empty()), "t").status())
                .isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        hits = List.of(body);
        active = false;
        assertThat(service.answer("创建旅程第二步怎么做", session(empty()), "t").status())
                .isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        assertThat(generationCount).isZero();
    }

    @Test void switchingProcedureOrAskingCompoundQuestionDoesNotSelectCreationStep() {
        var opened = (HarnessContext) empty().resolve("怎么创建旅程").next();
        var switched = (HarnessContext) withTurn(opened, "other").resolve("那怎么发布用户旅程").next();
        assertThat(withTurn(switched, "next").resolve("第二步呢？").clarification()).isNotNull();
        service.answer("创建旅程第二步怎么做？支持哪些渠道？", session(empty()), "t");
        assertThat(queries).hasSize(2);
        assertThat(queries.getFirst().query()).doesNotContain("向工作流程中添加组件");
    }

    private static Evidence item(String id, String section, String text) {
        return new Evidence(id, "v", "创建旅程", section, SOURCE, text);
    }

    private static HarnessContext empty() {
        return new HarnessContext(Map.of(), false, "initial", 4096);
    }

    private static HarnessContext withTurn(HarnessContext context, String turn) {
        return new HarnessContext(context.slots(), context.pending(), turn, context.budget());
    }

    private static SessionStore.Session session(HarnessContext context) {
        return SessionStore.restored("session", "visitor", context);
    }
}
