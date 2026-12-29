package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class General014Test {
    private final ObjectMapper mapper=new ObjectMapper();
    private final GeneralAgentRuntime runtime=new GeneralAgentRuntime(mapper);

    private ObjectNode call(int id,String name,String args){
        var msg=mapper.createObjectNode().put("role","assistant");
        msg.putArray("tool_calls").addObject().put("id","call"+id).putObject("function")
            .put("name",name).put("arguments",args);
        return msg;
    }

    @Test void repeatedCallsStopBeforeThirdExecution(){
        var models=new AtomicInteger();
        var tools=new AtomicInteger();
        assertThatThrownBy(()->runtime.run(mapper.createArrayNode(),(type,body)->{
            if(type.equals("model"))return call(models.incrementAndGet(),"get_weather","{}");
            tools.incrementAndGet();
            return mapper.createObjectNode().put("result","ok");
        },e->{})).isInstanceOf(IllegalStateException.class);
        assertThat(tools.get()).isEqualTo(2);
    }

    @Test void untrustedLinkDoesNotReachTool(){
        var messages=mapper.createArrayNode();
        runtime.run(messages,(type,body)->{
            assertThat(type).isEqualTo("model");
            return messages.isEmpty()?call(1,"web_fetch","{\"url\":\"https://example.com\"}"):
                    mapper.createObjectNode().put("content","clarify");
        },e->{});
        assertThat(messages.get(1).path("tool_call_id").asText()).isEqualTo("call1");
        assertThat(messages.get(1).path("content").asText()).contains("error");
    }

    @Test void modelBudgetEnforced(){
        var count=new AtomicInteger();
        assertThatThrownBy(()->runtime.run(mapper.createArrayNode(),(type,body)->{
            if(type.equals("tool")) return mapper.createObjectNode().putArray("result").objectNode();
            int n=count.incrementAndGet();
            return call(n,"web_search","{\"query\":\"q"+n+"\"}");
        },e->{})).isInstanceOf(IllegalStateException.class);
        assertThat(count.get()).isEqualTo(8);
    }
}
