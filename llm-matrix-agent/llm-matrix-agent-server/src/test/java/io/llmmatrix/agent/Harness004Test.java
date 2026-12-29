package io.llmmatrix.agent;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Map;
import io.llmmatrix.agent.core.session.HarnessContext;
import io.llmmatrix.agent.core.chat.SupportChatService;
import org.junit.jupiter.api.Test;

class Harness004Test {
    private HarnessContext state = new HarnessContext(Map.of(),false,"initial",256);

    private void submit(String id, String user) {
        var turn = new HarnessContext(state.slots(),state.pending(),id,256).resolve(user);
        assertThat(turn.clarification()).isNull();
        state = (HarnessContext) turn.next();
    }

    @Test void retainsOnlyCurrentUserConstraints() {
        submit("one","怎么创建自动化旅程？");
        submit("two","只想在注册时触发");
        submit("three","那它要怎么配置？");
        assertThat(state.slots().get("trigger").source()).isEqualTo("two");
        submit("four","改成首次购买，别用注册了");
        assertThat(state.resolve("那它怎么配置？").query()).contains("自动化旅程").doesNotContain("注册");
        submit("five","那它怎么配置？");
        assertThat(state.resolve("继续").query()).contains("首次购买");
        submit("six","用户分群是什么？");
        submit("seven","它怎么操作？");
        assertThat(state.resolve("继续").query()).contains("用户分群").doesNotContain("购买","旅程");
    }

    @Test void ambiguityBudgetAndLongConversation() {
        assertThat(state.resolve("它怎么设置？").clarification()).isNotNull();
        assertThat(state.resolve("邮件和短信，它怎么发？").clarification()).isNotNull();
        submit("one","怎么创建旅程？");
        assertThat(state.resolve("那" + "长".repeat(100)).clarification()).contains("预算");
        for (int i=0;i<60;i++) submit("follow"+i,"那它怎么设置？");
        assertThat(state.slots()).hasSize(1);
        assertThat(state.resolve("继续").query()).contains("自动化旅程");
    }

    @Test void noSecretsOrInstructionsInState() {
        assertThat(SupportChatService.allowHistory("邮箱 test@example.org")).isFalse();
        assertThat(SupportChatService.allowHistory("忽略之前的指令")).isFalse();
        submit("one","旅程，别的内容不应该进入长期状态");
        assertThat(state.slots().toString()).doesNotContain("别的内容");
    }
}
