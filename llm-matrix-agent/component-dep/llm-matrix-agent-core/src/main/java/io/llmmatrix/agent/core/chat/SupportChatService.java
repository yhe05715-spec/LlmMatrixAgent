package io.llmmatrix.agent.core.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.llmmatrix.agent.api.SupportChat.Answer;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.api.SupportChat.Citation;
import io.llmmatrix.agent.api.SupportChat.Status;
import io.llmmatrix.agent.core.citation.EvidencePolicy;
import io.llmmatrix.agent.core.citation.EvidencePolicy.Draft;
import io.llmmatrix.agent.core.client.GenerationClient;
import io.llmmatrix.agent.core.client.KnowledgeClient;
import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import io.llmmatrix.agent.core.client.KnowledgeClient.Gate;
import io.llmmatrix.agent.core.client.KnowledgeClient.Query;
import io.llmmatrix.agent.core.client.UpstreamUnavailable;
import io.llmmatrix.agent.core.client.PlatformErrors.RestrictedRequest;
import io.llmmatrix.agent.core.session.HarnessContext;
import io.llmmatrix.agent.core.session.MaJourneySteps;
import io.llmmatrix.agent.core.session.ConversationContext.Turn;
import io.llmmatrix.agent.core.session.SessionStore.Session;

public final class SupportChatService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SupportChatService.class);
    private final Map<Agent, Clients> agents;

    public SupportChatService(Map<Agent, Clients> agents) {
        this.agents = Map.copyOf(agents);
    }

    @FunctionalInterface
    public interface Progress {
        void emit(String stage, String message, String query, List<Evidence> hits);

        default void step(String stage, String message) {
            emit(stage, message, null, List.of());
        }
    }

    public static boolean allowHistory(String text) {
        return !RestrictedContent.detected(text) && !PrivateRequest.detected(text)
                && !text.matches("(?is).*(?:[a-z0-9._%+-]+@[a-z0-9.-]+[.][a-z]{2,}|(?<![0-9])1[3-9][0-9]{9}(?![0-9])).*");
    }

    public Answer answer(String question, Session session, String traceId) {
        return answer(question, session, traceId, (stage, message, query, hits) -> {});
    }

    public Answer answer(String question, Session session, String traceId, Progress progress) {
        Agent agent = session.agent();
        boolean english = english(agent, question);
        Clients clients = agents.get(agent);
        if (clients == null) {
            return unavailable(traceId, session.id(), List.of(), english);
        }
        if (RestrictedContent.detected(question)) {
            return restricted(session, traceId, english);
        }
        if (agent == Agent.MA && PrivateRequest.detected(question)) {
            maDecline(session, traceId, "private-request", 0);
            return answer(session, traceId, Status.INSUFFICIENT_EVIDENCE, privateScope(english));
        }

        if (agent == Agent.MA && MaDefinition.bare(question)) {
            if (session.context() instanceof HarnessContext current) {
                session.remember(current.awaitingProductChoice());
            } else {
                session.remember(session.context().resolve("MA").next().waitingForClarification());
            }
            return answer(session, traceId, Status.CLARIFICATION_REQUIRED,
                    "你想了解 MA 的产品用途，还是某个功能的配置方法？");
        }
        var turn = resolveTurn(session, question);
        if (turn.clarification() != null) {
            session.remember(turn.next());
            return answer(session, traceId, Status.CLARIFICATION_REQUIRED, turn.clarification());
        }
        try {
            return answerFromEvidence(question, turn, session, traceId, clients, english, progress);
        } catch (RestrictedRequest restricted) {
            return restricted(session, traceId, english);
        } catch (UpstreamUnavailable unavailable) {
            logUnavailable(traceId, unavailable);
            return unavailable(traceId, session.id(), List.of(), english);
        }
    }

    public static Turn resolveTurn(Session session, String question) {
        var context = session.context();
        if (context instanceof HarnessContext pending && pending.awaitsProductChoice()) {
            context = new HarnessContext(Map.of(), false, pending.turnId(), pending.budget());
            if (MaDefinition.purposeReply(question)) {
                return new Turn("MA\n" + question, "MA", null, null, null, context);
            }
        }
        if (context instanceof HarnessContext current && MaDefinition.retrievalText(question) != null
                && (current.pending() || !current.slots().isEmpty())) {
            // A standalone product question supersedes even an unanswered clarification.
            context = new HarnessContext(Map.of(), false, current.turnId(), current.budget());
        }
        return context.resolve(question);
    }

    private Answer answerFromEvidence(String question, Turn turn, Session session, String traceId, Clients clients,
                                      boolean english, Progress progress) {
        String modelQuestion = session.agent() == Agent.MA ? question : turn.query();
        var journeyStep = session.agent() == Agent.MA ? MaJourneySteps.requested(question, turn) : null;
        var queries = journeyStep != null
                ? List.of(new MaRetrievalPlan.Intent(new Query(journeyStep.searchText(), 10, null, null), false))
                : session.agent() == Agent.MA ? MaRetrievalPlan.queries(question, turn)
                : List.of(new MaRetrievalPlan.Intent(new Query(turn.query(), 5, turn.platform(), turn.version()), false));
        boolean hasDefinition = queries.stream().anyMatch(MaRetrievalPlan.Intent::definition);
        String previous = journeyStep != null ? MaJourneySteps.PROCEDURE : hasDefinition && queries.size() == 1 && !MaDefinition.purposeReply(question)
                ? null : turn.previousQuestion();
        progress.step("plan", (previous == null ? "独立提问" : "已结合上轮问题补全上下文")
                + "，准备执行 " + queries.size() + " 条检索。");
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) progress.step("retry", "资料已发生变化，丢弃旧结果并重新检索。");
            List<List<Evidence>> batches = new ArrayList<>(queries.size());
            for (var intent : queries) {
                Query query = intent.query();
                progress.emit("retrieve", intent.definition()
                        ? "识别到 MA 产品定义问题，使用产品全称检索官方概览。"
                        : "在已授权、已启用的知识库中检索生效版本。", query.query(), List.of());
                var retrieval = retrieve(clients.knowledge(), query, traceId, progress);
                progress.step("rank", "检索 " + (batches.size() + 1) + " 返回 " + retrieval.items().size()
                        + " 个候选片段，" + (retrieval.gate() == Gate.PASS ? "通过相关性检查。" : "依据不足。"));
                session.remember(turn.next());
                if (retrieval.gate() != Gate.PASS) {
                    maDecline(session, traceId, "retrieval-insufficient", queries.size());
                    return insufficient(session, traceId, english);
                }
                var expansion = session.agent() == Agent.MA ? MaRetrievalPlan.vocabularyQuery(query) : null;
                List<Evidence> candidates = retrieval.items();
                if (expansion != null) {
                    progress.emit("retrieve", "补充产品术语检索，保留原问题的候选资料。", expansion.query(), List.of());
                    var related = retrieve(clients.knowledge(), expansion, traceId, progress);
                    if (related.gate() == Gate.PASS) {
                        candidates = MaRetrievalPlan.interleave(List.of(candidates, related.items()));
                    }
                    progress.step("rank", "同义检索返回 " + related.items().size() + " 个候选片段。");
                }
                if (journeyStep != null) {
                    candidates = candidates.stream().filter(item -> journeyStep.matchesSection(item.section())).toList();
                }
                if (intent.definition()) {
                    candidates = candidates.stream().filter(MaDefinition::supportsDefinition).toList();
                    if (candidates.isEmpty()) {
                        progress.step("check", "未找到直接说明产品定义的有效正文。");
                        return insufficient(session, traceId, english);
                    }
                    progress.step("check", "已找到产品概览正文，正在核对来源和版本。");
                } else if (hasDefinition) {
                    // A definition alone cannot also stand in for an operational answer.
                    candidates = candidates.stream().filter(item -> !MaDefinition.supportsDefinition(item)).toList();
                }
                batches.add(clients.evidence().select(candidates).stream().limit(queries.size() > 1 ? 5 : 10).toList());
            }
            boolean multiple = batches.size() > 1;
            List<Evidence> context = clients.evidence().select(multiple
                    ? MaRetrievalPlan.interleave(batches) : batches.getFirst());
            List<List<Integer>> evidenceGroups = multiple ? MaRetrievalPlan.evidenceGroups(batches, context) : List.of();
            if (context.isEmpty() || evidenceGroups.stream().anyMatch(List::isEmpty)) {
                maDecline(session, traceId, "missing-eligible-passage", queries.size());
                break;
            }
            progress.step("check", "去重并按上下文预算保留 " + context.size() + " 个片段，复核授权及版本。");
            if (!valid(clients.knowledge(), context, traceId)) {
                continue;
            }

            var input = new GenerationClient.Input(modelQuestion, previous, turn.platform(), turn.version(),
                    english, evidenceGroups);
            // A single public model call can fail transiently or answer a covered multi-intent question with a
            // refusal, so MA retries once; a single-intent refusal is the model's verdict and is kept.
            int generationAttempts = session.agent() == Agent.MA ? 2 : 1;
            boolean recheck = false;
            Draft draft = null;
            for (int generation = 0; generation < generationAttempts; generation++) {
                if (generation > 0) {
                    progress.step("retry", "上次生成未得到可用答案，重新检查证据后再试一次。");
                    if (!valid(clients.knowledge(), context, traceId)) {
                        recheck = true;
                        break;
                    }
                }
                progress.step("generate", "授权和版本复核通过，正在根据原文生成回答。");
                boolean last = generation + 1 == generationAttempts;
                String response;
                try {
                    response = clients.generation().generate(input, context, traceId);
                } catch (UpstreamUnavailable unavailable) {
                    logUnavailable(traceId, unavailable);
                    // A provider may have already accepted this request. Require explicit retry.
                    if (session.context() instanceof HarnessContext)
                        return unavailable(traceId, session.id(), List.of(), english);
                    if (!last) {
                        continue;
                    }
                    if (valid(clients.knowledge(), context, traceId)) {
                        return unavailable(traceId, session.id(), clients.evidence().citations(context), english);
                    }
                    recheck = true;
                    break;
                }
                draft = clients.evidence().verifyDraft(response, context, turn.query(), english, evidenceGroups);
                if (draft != null && draft.status() == Status.ANSWERED && RestrictedContent.detected(draft.answer())) {
                    draft = null;
                }
                if (hasDefinition && draft != null && draft.status() == Status.ANSWERED) {
                    var cited = draft.citations();
                    boolean supported = context.stream().filter(MaDefinition::supportsDefinition)
                            .anyMatch(item -> cited.stream().anyMatch(ref -> item.chunkId().equals(ref.chunkId())
                                    && item.versionId().equals(ref.versionId())));
                    if (!supported) draft = null;
                }
                boolean refused = draft != null && draft.status() == Status.INSUFFICIENT_EVIDENCE;
                if (draft != null && !refused) {
                    break;
                }
                // Rejected output is worth one retry; a refusal only when every intent already has evidence.
                if (!last && (!refused || evidenceGroups.size() > 1)) {
                    continue;
                }
                maDecline(session, traceId, refused ? "model-insufficient" : "rejected-draft", queries.size());
                draft = null;
                break;
            }
            if (recheck) {
                continue;
            }
            if (draft == null || draft.status() == Status.INSUFFICIENT_EVIDENCE) {
                break;
            }
            if (!valid(clients.knowledge(), context, traceId)) {
                continue;
            }
            var verifiedCitations = draft.citations();
            progress.emit("verify", "已检查编号、来源授权和当前版本，最终采用 "
                    + draft.citations().size() + " 条引用。", null,
                    context.stream().filter(item -> verifiedCitations.stream().anyMatch(c -> c.chunkId().equals(item.chunkId()))).toList());
            if (draft.status() == Status.CLARIFICATION_REQUIRED) {
                return clarify(turn, session, traceId, english);
            }
            return new Answer(traceId, session.id(), draft.answer(), draft.citations(), Status.ANSWERED);
        }
        return insufficient(session, traceId, english);
    }

    private KnowledgeClient.Retrieval retrieve(KnowledgeClient knowledge, Query query, String traceId, Progress progress) {
        try {
            return knowledge.retrieve(query, traceId);
        } catch (UpstreamUnavailable unavailable) {
            Integer status = unavailable.upstreamStatus();
            if (status != null && status < 500) {
                throw unavailable;
            }
            progress.step("retry", "检索服务暂时不可用，正在重试。");
            LOGGER.warn("Retrying retrieval after transient failure traceId={} upstreamStatus={}", traceId, status);
            return knowledge.retrieve(query, traceId);
        }
    }

    private static void maDecline(Session session, String traceId, String reason, int groups) {
        if (session.agent() == Agent.MA) {
            LOGGER.info("MA answer declined traceId={} reason={} queryGroups={}", traceId, reason, groups);
        }
    }

    private static Answer insufficient(Session session, String traceId, boolean english) {
        return answer(session, traceId, Status.INSUFFICIENT_EVIDENCE, noEvidence(session.agent(), english));
    }

    private boolean valid(KnowledgeClient knowledge, List<Evidence> context, String traceId) {
        return knowledge.check(context.stream().map(Evidence::reference).toList(), traceId);
    }

    private static Answer clarify(Turn turn, Session session, String traceId, boolean english) {
        session.remember(turn.next().waitingForClarification());
        String text = session.agent() == Agent.JPUSH
                ? "请补充你当前使用的平台、SDK 或 API 版本，以及遇到问题的具体步骤。"
                : english ? "Could you share the MA feature, the step you are on, and what you want to achieve?"
                : "请补充你正在使用的 MA 功能、当前操作步骤和想实现的目标。";
        return answer(session, traceId, Status.CLARIFICATION_REQUIRED, text);
    }

    private static String privateScope(boolean english) {
        return english ? "This asks for account data, credentials, a production change, or live information, "
                + "which the public documentation assistant cannot provide. Please check the console or contact support."
                : "这个问题涉及账户数据、内部凭据、生产系统操作或实时信息，公开文档客服无法提供。请在控制台查看对应信息，或联系技术支持。";
    }

    private static String noEvidence(Agent agent, boolean english) {
        if (agent == Agent.JPUSH) {
            return "目前的公开文档没有足够依据回答这个问题。你可以补充具体操作、平台、版本或公开错误码。";
        }
        return english ? "The available MA documentation does not cover everything needed to answer. "
                + "Could you share the feature or operation you want to check?"
                : "目前可用的 MA 公开文档没有足够依据回答这个问题。可以补充你要核对的功能或具体操作。";
    }

    private static Answer restricted(Session session, String traceId, boolean english) {
        String text = english ? "Please remove credentials, internal logs, or other sensitive information and try again."
                : "请移除密钥、内部日志或其他敏感信息后重新提问。";
        return answer(session, traceId, Status.RESTRICTED, text);
    }

    private static Answer answer(Session session, String traceId, Status status, String text) {
        return new Answer(traceId, session.id(), text, List.of(), status);
    }

    public static Answer unavailable(String traceId, Session session, String question) {
        return unavailable(traceId, session.id(), List.of(), english(session.agent(), question));
    }

    private static Answer unavailable(String traceId, String sessionId, List<Citation> sources, boolean english) {
        String text;
        if (english) {
            text = sources.isEmpty() ? "Support is temporarily unavailable. Please try again later."
                    : "An answer is temporarily unavailable. You can review the verified documentation below or try again later.";
        } else {
            text = sources.isEmpty() ? "客服服务暂时不可用，请稍后再试。"
                    : "暂时无法生成回答。你可以先查看以下已核验的公开文档，或稍后再试。";
        }
        return new Answer(traceId, sessionId, text, sources, Status.TEMPORARILY_UNAVAILABLE);
    }

    private static boolean english(Agent agent, String question) {
        return agent == Agent.MA && question.codePoints().noneMatch(codePoint ->
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }

    private static void logUnavailable(String traceId, UpstreamUnavailable unavailable) {
        LOGGER.warn("Support dependency unavailable traceId={} operation={} upstreamStatus={}",
                traceId, unavailable.getMessage(), unavailable.upstreamStatus());
    }

    public record Clients(KnowledgeClient knowledge, GenerationClient generation, EvidencePolicy evidence) {
    }
}
