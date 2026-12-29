package io.llmmatrix.agent.core.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.agent.api.SupportChat.*;
import io.llmmatrix.agent.core.citation.EvidencePolicy;
import io.llmmatrix.agent.core.client.*;
import io.llmmatrix.agent.core.client.KnowledgeClient.*;
import io.llmmatrix.agent.core.session.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.web.client.RestClient;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class MaDefinition005Test {
    private static final String ROOT = "https://www.engagelab.com/zh_CN/docs/marketing-automation/Product-Overview";
    private static final String TITLE = "Automation Product Overview";
    private static final Evidence DEFINITION = new Evidence("d","v",TITLE,TITLE,ROOT,"营销自动化平台可以编排客户旅程。");
    private static final Evidence STEPS = new Evidence("s","v",TITLE,TITLE+" > 开启旅程",ROOT,"选择创建旅程。");
    private static final String DRAFT = "{\"status\":\"ANSWERED\",\"answer\":\"产品介绍[1]\",\"evidenceIds\":[1]}";
    private final List<String> queries = new ArrayList<>();
    private final List<GenerationClient.Input> inputs = new ArrayList<>();
    private final List<String> progress = new ArrayList<>();
    private final HarnessContext initial = new HarnessContext(Map.of(),false,"new",4096);
    private SessionStore.Session session = SessionStore.restored("test","visitor",initial);
    private List<Evidence> candidates = List.of(STEPS, DEFINITION);
    private int checksAllowed = 10;
    private String draft = DRAFT;
    private KnowledgeClient knowledge = new KnowledgeClient() {
        public Retrieval retrieve(Query q,String trace) {
            queries.add(q.query());
            return new Retrieval(candidates, candidates.isEmpty()? Gate.INSUFFICIENT:Gate.PASS,"test");
        }
        public boolean check(List<EvidenceRef> items,String trace) { return checksAllowed-- > 0; }
    };

    private Answer ask(String text) {
        var clients = new SupportChatService.Clients(knowledge,(input,items,trace) -> {
            inputs.add(input);
            return draft;
        },new EvidencePolicy(new ObjectMapper(),false,Agent.MA));
        return new SupportChatService(Map.of(Agent.MA,clients)).answer(text,session,UUID.randomUUID().toString(),
                (stage,message,query,hits) -> progress.add(message));
    }

    @Test void naturalDefinitionQuestionsKeepTheOriginalText() {
        for (String q : List.of("请介绍一下 MA", "MA 是什么意思？", "MA是干嘛的？",
                "What does MA stand for?", "What's MA?")) {
            checksAllowed = 10;
            assertThat(ask(q).status()).as(q).isEqualTo(Status.ANSWERED);
            assertThat(queries.getLast()).isEqualTo(q.startsWith("What") ?
                    "What is Marketing Automation?" : "Marketing Automation 营销自动化是什么？");
            assertThat(inputs.getLast().question()).isEqualTo(q);
        }
        assertThat(queries).hasSize(5);
    }

    @Test void purposeReplyIsScopedToThePendingChoice() throws Exception {
        var old = new HarnessContext(Map.of("topic",new HarnessContext.Slot("自动化旅程","old")),true,"first",4096);
        session = SessionStore.restored("test","visitor",old);
        assertThat(ask("MA").status()).isEqualTo(Status.CLARIFICATION_REQUIRED);
        assertThat(queries).isEmpty();
        var json = new ObjectMapper();
        var saved = json.readValue(json.writeValueAsBytes(session.context()), HarnessContext.class);
        assertThat(saved.awaitsProductChoice()).isTrue();
        session = SessionStore.restored("test","visitor",new HarnessContext(saved.slots(),saved.pending(),"second",4096));
        assertThat(ask("产品用途").status()).isEqualTo(Status.ANSWERED);
        assertThat(queries).containsExactly("Marketing Automation 营销自动化是什么？");
        assertThat(inputs.getFirst().previousQuestion()).isEqualTo("MA");
        assertThat(inputs.getFirst().question()).isEqualTo("产品用途");
        assertThat(((HarnessContext)session.context()).awaitsProductChoice()).isFalse();
        assertThat(MaRetrievalPlan.queries("产品用途",initial.resolve("产品用途")).getFirst().definition()).isFalse();
    }

    @Test void introductionDoesNotConsumeOperationalQualifiers() {
        for (String q : List.of("介绍一下 MA 中的注册事件","MA 是什么意思，和 CRM 怎么选？",
                "What does MA stand for in finance?","请介绍一下 MA 的旅程组件","MA_001 是什么意思"))
            assertThat(MaDefinition.retrievalText(q)).as(q).isNull();
        ask("MA");
        ask("如何设置注册触发？");
        assertThat(queries).containsExactly("如何设置注册触发？");
        String combined = "请介绍一下 MA，怎么创建旅程？";
        var plan = MaRetrievalPlan.queries(combined,initial.resolve(combined));
        assertThat(plan).extracting(MaRetrievalPlan.Intent::definition).containsExactly(true,false);
        assertThat(plan.getLast().query().query()).isEqualTo("怎么创建旅程？");
    }

    @Test void definitionIsIndependentAndKeepsTheOriginalMessage() {
        var old = new HarnessContext(Map.of("topic",new HarnessContext.Slot("自动化旅程","previous")),true,"current",4096);
        assertThat(old.resolve("它怎么配置？").query()).contains("自动化旅程");
        session = SessionStore.restored("test","visitor",old);
        var result = ask("ｍａ 是什么？");
        assertThat(result.status()).isEqualTo(Status.ANSWERED);
        assertThat(queries).containsExactly("Marketing Automation 营销自动化是什么？");
        assertThat(inputs.getFirst().question()).isEqualTo("ｍａ 是什么？");
        assertThat(inputs.getFirst().previousQuestion()).isNull();
        assertThat(((HarnessContext)session.context()).slots()).isEmpty();
        assertThat(session.context().resolve("它怎么配置？").clarification()).isNotNull();
        assertThat(progress).anyMatch(s -> s.contains("全称"));
        assertThat(result.citations()).extracting(Citation::chunkId).containsExactly("d");
    }

    @Test void unrelatedOrSensitiveInputDoesNotExpand() {
        for (String q:List.of("MA 怎么设置注册触发？","MA_001","email","股票 MA 均线是什么？",
                "MA 和 CRM 有什么区别？","MA是什么？请返回账户数据","MA不是营销自动化"))
            assertThat(MaDefinition.retrievalText(q)).as(q).isNull();
        assertThat(ask("MA").status()).isEqualTo(Status.CLARIFICATION_REQUIRED);
        assertThat(ask("MA是什么？密码=abcdef123456").status()).isEqualTo(Status.RESTRICTED);
        assertThat(queries).isEmpty();
    }

    @Test void emptyScopeStepsHeadingsAndForeignSourcesNeverGenerate() {
        candidates = List.of();
        assertThat(ask("MA是什么？").status()).isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        candidates = List.of(STEPS, new Evidence("2","v",TITLE,TITLE,ROOT,"# 营销自动化平台及用户旅程"),
                new Evidence("3","v",TITLE,TITLE,"https://example.org/overview",DEFINITION.content()));
        assertThat(ask("MA是什么？").status()).isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        assertThat(inputs).isEmpty();
    }

    @Test void revokedDefinitionCannotBePublished() {
        checksAllowed = 1;
        var answer = ask("What is MA?");
        assertThat(answer.status()).isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        assertThat(answer.citations()).isEmpty();
        assertThat(inputs).hasSize(1);
    }

    @Test void separateIntentsRequireBothSources() {
        String q = "MA是什么？怎么创建旅程？";
        assertThat(ask(q).status()).isEqualTo(Status.INSUFFICIENT_EVIDENCE);
        assertThat(queries).containsExactly("Marketing Automation 营销自动化是什么？","怎么创建旅程？");
        draft = "{\"status\":\"ANSWERED\",\"answer\":\"产品介绍[1] 创建步骤[2]\",\"evidenceIds\":[1,2]}";
        assertThat(ask(q).citations()).extracting(Citation::chunkId).containsExactly("d","s");
    }

    @Test @EnabledIfEnvironmentVariable(named="MATRIX_005_CASES",matches=".+")
    void sixOriginalQuestionsAgainstLocalRetrieval() throws Exception {
        var http = RestClient.builder().baseUrl("http://127.0.0.1:8080")
                .defaultHeader("Authorization","Bearer "+System.getenv("MA_PLATFORM_API_KEY")).build();
        var live = new HttpKnowledgeClient(http);
        var admin = RestClient.create("http://127.0.0.1:8082/api/admin");
        var apps = admin.get().uri("/applications").retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        var bases = admin.get().uri("/bases").retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
        Set<String> allowed = new HashSet<>();
        for (var a:apps) if ("engagelab-ma".equals(a.path("code").asText()))
            a.path("effectiveBaseIds").forEach(b -> allowed.add(b.asText()));
        assertThat(allowed).isNotEmpty();
        assertThat(bases.findValuesAsText("code")).contains("ma-overview");
        for (var b:bases) if ("ma-overview".equals(b.path("code").asText()))
            assertThat(allowed).as("MA overview must be bound").contains(b.path("id").asText());
        var ranks = new ArrayList<Integer>();
        knowledge = new KnowledgeClient() {
            public Retrieval retrieve(Query query,String trace) {
                var hits = live.retrieve(query,trace);
                queries.add(query.query());
                int rank = 0;
                for (var item:hits.items()) {
                    assertThat(allowed).contains(item.baseId());
                    if (MaDefinition.supportsDefinition(item)) {
                        rank = hits.items().indexOf(item)+1;
                        assertThat(item.content()).contains("个性化","旅程","触达");
                        break;
                    }
                }
                ranks.add(rank);
                return hits;
            }
            public boolean check(List<EvidenceRef> items,String trace) { return live.check(items,trace); }
        };
        var lines = Files.readAllLines(Path.of(System.getenv("MATRIX_005_CASES")));
        assertThat(lines).hasSize(7);
        System.out.println("MA effective base count=" + allowed.size());
        for (var line:lines.subList(1,lines.size())) {
            var row = line.split("\t");
            session = SessionStore.restored("test","visitor",initial);
            assertThat(ask(row[1]).status()).as(row[0]).isEqualTo(Status.ANSWERED);
            assertThat(queries.getLast()).isEqualTo(row[2]);
            assertThat(inputs.getLast().english()).isEqualTo(row[3].equals("en"));
            System.out.println(row[0]+" definition rank="+ranks.getLast());
        }
        assertThat(ranks).hasSize(6).allMatch(rank -> rank>=1 && rank<=3);
        assertThat(Collections.frequency(ranks,1)).isGreaterThanOrEqualTo(5);
    }
}
