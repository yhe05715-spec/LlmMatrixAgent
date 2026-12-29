package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.node.*;
import java.util.function.*;

interface AgentRuntime {
    ObjectNode run(ArrayNode messages, BiFunction<String,ObjectNode,ObjectNode> platform, Consumer<String> progress);
}
