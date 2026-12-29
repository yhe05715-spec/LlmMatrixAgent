package io.llmmatrix.agent.core.chat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;

import io.llmmatrix.agent.api.SupportChat;
import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import io.llmmatrix.agent.core.client.KnowledgeClient.EvidenceRef;
import io.llmmatrix.agent.core.client.KnowledgeClient.Query;
import io.llmmatrix.agent.core.session.ConversationContext.Turn;

final class MaRetrievalPlan {

    private static final int TOP_K = 5;
    private static final String JOURNEY = "(?:EngageLab\\s*)?(?:MA\\s*(?:的\\s*)?)?(?:用户)?旅程(?:功能)?";
    private static final String HOW_TO_USE = "(?:如何|怎么|怎样|咋)(?:使用|用|操作|上手|入门)";
    private static final String END = "\\s*[？?。!.！]*$";
    private static final Pattern GENERAL_JOURNEY_ZH = Pattern.compile(
            "^(?:" + JOURNEY + "\\s*" + HOW_TO_USE + "|" + HOW_TO_USE + "\\s*" + JOURNEY + ")" + END,
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GENERAL_JOURNEY_EN = Pattern.compile(
            "^how\\s+(?:do\\s+(?:i|we)|can\\s+(?:i|we)|to)\\s+(?:use|get started with)\\s+"
                    + "(?:(?:a|the|engagelab|ma|user)\\s+)*journeys?" + END,
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CLAUSE_BOUNDARY = Pattern.compile(
            "[?？;；,，]\\s*(?=\\S)|\\s+and\\s+(?=(?:how|what|when|where|which|why|can|does|is|use)\\b)"
                    + "|(?<=\\p{IsHan})(?=(?:并|以及|同时)(?:且)?(?:用|使用|设置|创建|触发|配置))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUESTION = Pattern.compile(
            "如何|怎么|怎样|咋|什么|哪(?:[一二两三四五六七八九十0-9几]+)?[些个种里类项步层条]"
                    + "|多少|何时|几(?:个|种|类|项|步|层|条)|分为|分成|[吗么呢]"
                    + "|\\b(?:how|what|when|where|which|why)\\b|^(?:can|does|is|are|should)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ACTION = Pattern.compile(
            "^(?:并且?|再|以及|同时|然后)\\s*(?:用|使用|设置|创建|触发|配置)|^use\\s+\\S.+\\bto\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHANNEL = Pattern.compile("通道|渠道|(?i:channel)");
    private static final Pattern PROVIDER = Pattern.compile(
            "第三方|其他服务商|其它服务商|额外|更多通道|其他渠道|(?i:third[ -]party|additional channels?|other providers?)");
    private static final Pattern REFERENCE = Pattern.compile("它|这个|这些|该事件|\\b(?:it|them|those)\\b",
            Pattern.CASE_INSENSITIVE);

    private MaRetrievalPlan() {
    }

    record Intent(Query query, boolean definition) {}

    private static Intent intent(String clause, String prior) {
        String definition = MaDefinition.retrievalText(clause);
        return definition == null
                ? new Intent(query(contextualize(normalize(clause), prior)), false)
                : new Intent(query(definition), true);
    }

    static List<Intent> queries(String question, Turn turn) {
        if ("MA".equals(turn.previousQuestion()) && MaDefinition.purposeReply(question)) {
            return List.of(new Intent(query(MaDefinition.purposeQuery(question)), true));
        }
        var boundaries = CLAUSE_BOUNDARY.matcher(question);
        while (boundaries.find()) {
            String first = question.substring(0, boundaries.start()).strip();
            String second = question.substring(boundaries.end()).strip();
            boolean continuedAction = ACTION.matcher(second).find();
            boolean firstQuestion = QUESTION.matcher(first).find() || MaDefinition.retrievalText(first) != null;
            if (firstQuestion && (QUESTION.matcher(second).find() || continuedAction
                    || MaDefinition.retrievalText(second) != null)) {
                String prior = continuedAction || REFERENCE.matcher(second).find() ? first : turn.previousQuestion();
                return List.of(intent(first, turn.previousQuestion()), intent(second, prior));
            }
        }
        return List.of(intent(question, turn.previousQuestion()));
    }

    private static Query query(String text) {
        return new Query(text, TOP_K, null, null);
    }

    private static String normalize(String question) {
        if (GENERAL_JOURNEY_ZH.matcher(question).matches()) {
            return "如何创建用户旅程，用户旅程操作步骤";
        }
        if (GENERAL_JOURNEY_EN.matcher(question).matches()) {
            return "How to create a user journey, journey setup steps";
        }
        return question;
    }

    // Keep the actual question as the primary query. A taxonomy lookup complements it
    // without becoming a separate required intent or manufacturing an answer.
    static Query vocabularyQuery(Query original) {
        String text = original.query();
        return CHANNEL.matcher(text).find() && PROVIDER.matcher(text).find()
                ? query("触达通道支持 第三方服务商 其他消息通道") : null;
    }

    private static String contextualize(String question, String prior) {
        if (prior != null && prior.length() + 1 + question.length() <= SupportChat.MAX_QUESTION_LENGTH) {
            return prior + "\n" + question;
        }
        return question;
    }

    static List<Evidence> interleave(List<List<Evidence>> groups) {
        List<Evidence> result = new ArrayList<>();
        for (int rank = 0; rank < TOP_K; rank++) {
            for (var group : groups) {
                if (rank < group.size()) {
                    result.add(group.get(rank));
                }
            }
        }
        return result;
    }

    static List<List<Integer>> evidenceGroups(List<List<Evidence>> groups, List<Evidence> selected) {
        var ids = new HashMap<EvidenceRef, Integer>();
        for (int index = 0; index < selected.size(); index++) {
            ids.put(selected.get(index).reference(), index + 1);
        }
        return groups.stream().map(group -> group.stream().filter(item -> item != null && ids.containsKey(item.reference()))
                .map(item -> ids.get(item.reference())).distinct().toList()).toList();
    }
}
