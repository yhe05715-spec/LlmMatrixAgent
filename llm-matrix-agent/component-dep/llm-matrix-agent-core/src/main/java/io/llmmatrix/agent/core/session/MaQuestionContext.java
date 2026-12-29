package io.llmmatrix.agent.core.session;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import io.llmmatrix.agent.api.SupportChat;

record MaQuestionContext(String anchor, int age, boolean awaitingDetails) implements ConversationContext {

    static final MaQuestionContext EMPTY = new MaQuestionContext(null, 0, false);
    private static final int MAX_AGE = 10;
    private static final int HISTORY_BYTE_BUDGET = 2048;
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那|这样|这种|它|其中|还有|刚才|上面|前面|两者|这两个|下一步|接着|接下来|继续)"
                    + "|^(?:到|在|从)?(?:这|那)(?:一)?(?:步|阶段)"
                    + "|^(?:创建|设置|配置|保存|更新|发布|启用|停用|删除|触发|完成)(?:好|完)?(?:后|以后|之后)"
                    + "|^(?:还能|还可以|可以|能否|能不能|能|需要|要不要)[^，。！？?]{1,12}(?:吗|么|[?？])(?:[?？])?$"
                    + "|(?:用|把|给|让)(?:它|这个|这些|上述)"
                    + "|^(?:and\\b|then\\b|what about\\b|why\\s*\\??$|how so\\b)"
                    + "|\\b(?:it|that|those|them|both)(?:\\s*[?.!]?$|\\s+to\\b)",
            Pattern.CASE_INSENSITIVE);

    @Override
    public Turn resolve(String question) {
        boolean hasContext = anchor != null && age < MAX_AGE;
        boolean followUp = hasContext && (FOLLOW_UP.matcher(question).find()
                || (awaitingDetails && question.length() <= 100));
        String query = question;
        String previous = null;
        if (followUp && anchor.length() + question.length() + 1 <= SupportChat.MAX_QUESTION_LENGTH) {
            query = anchor + "\n" + question;
            previous = anchor;
        }
        String nextAnchor = followUp ? anchor : question;
        if (nextAnchor.getBytes(StandardCharsets.UTF_8).length > HISTORY_BYTE_BUDGET) {
            nextAnchor = null;
        }
        return new Turn(query, previous, null, null, null,
                new MaQuestionContext(nextAnchor, followUp ? age + 1 : 0, false));
    }

    @Override
    public MaQuestionContext waitingForClarification() {
        return new MaQuestionContext(anchor, age, true);
    }
}
