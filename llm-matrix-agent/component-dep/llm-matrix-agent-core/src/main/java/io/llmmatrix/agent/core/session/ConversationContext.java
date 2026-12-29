package io.llmmatrix.agent.core.session;

public sealed interface ConversationContext permits QuestionContext, MaQuestionContext, HarnessContext {

    Turn resolve(String question);

    ConversationContext waitingForClarification();

    record Turn(String query, String previousQuestion, String platform, String version, String clarification,
                ConversationContext next) {
    }
}
