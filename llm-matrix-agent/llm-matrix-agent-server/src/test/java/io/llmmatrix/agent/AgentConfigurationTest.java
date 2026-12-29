package io.llmmatrix.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.api.SupportChat.Status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AgentConfigurationTest {

    @ParameterizedTest
    @ValueSource(strings = {"", " ",
            "test-jpush-key", "embedded whitespace"})
    void disablesMaWhenItsCredentialIsMissingOrNotIndependent(String maKey) {
        var application = new AgentApplication();
        var service = application.supportChatService("http://127.0.0.1:1", "test-jpush-key", maKey,
                1, 1, false, new ObjectMapper());
        var sessions = application.sessionStore();
        var ma = sessions.acquire(null, "visitor", Agent.MA);
        var jpush = sessions.acquire(null, "visitor", Agent.JPUSH);
        // Both would fail the restricted-content check if registered. Neither needs an upstream server.
        String question = "Please use private-test";
        assertThat(service.answer(question, ma, "trace-ma").status()).isEqualTo(Status.TEMPORARILY_UNAVAILABLE);
        assertThat(service.answer(question, jpush, "trace-jpush").status()).isEqualTo(Status.RESTRICTED);
    }
}
