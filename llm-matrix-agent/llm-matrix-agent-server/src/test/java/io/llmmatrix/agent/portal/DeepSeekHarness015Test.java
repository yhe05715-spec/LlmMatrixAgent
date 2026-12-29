package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

class DeepSeekHarness015Test {
    final ObjectMapper json=new ObjectMapper();
    final DeepSeekHarnessRuntime runtime=new DeepSeekHarnessRuntime(json,"");

    @Test void readRequestsCannotExhaustModelBudget(){
        var clock=java.time.Clock.systemUTC();
        var metadata=new RequestLimits(clock,60,180);
        var generation=new RequestLimits(clock);
        for(int i=0;i<35;i++){
            assertThat(metadata.acquire(null,"visitor","address")).isNull();
            metadata.release();
        }
        for(int i=0;i<10;i++){
            assertThat(generation.acquire(null,"visitor","address")).isNull();
            generation.release();
        }
        assertThat(generation.acquire(null,"visitor","address")).isPositive();
    }

    @Test void realWorkerRejectsUnknownToolAndDoesNotRetryModelFailure() {
        var home=Path.of("../../llm-matrix-harness").toAbsolutePath().normalize();
        var official=new DeepSeekHarnessRuntime(json,home.toString());
        org.junit.jupiter.api.Assumptions.assumeTrue(official.available(),"Run setup-dsh.ps1 on Windows for worker checks");
        for(boolean providerFails:new boolean[]{true,false}){
            var modelCalls=new AtomicInteger();
            var tools=new AtomicInteger();
            var history=json.createArrayNode();
            history.addObject().put("role","user").put("content","test");
            assertThatThrownBy(()->official.run(history,(op,body)->{
                if(op.equals("catalog")){
                    var catalog=json.createObjectNode();
                    catalog.putArray("names").add("get_weather").add("shell");
                    return catalog;
                }
                if(op.equals("model")){
                    modelCalls.incrementAndGet();
                    assertThat(body.path("allowed").toString()).isEqualTo("[\"get_weather\"]");
                    if(providerFails)throw new IllegalStateException("synthetic outage");
                    return message("shell","{}");
                }
                tools.incrementAndGet();
                return json.createObjectNode();
            },s->{})).isInstanceOf(IllegalStateException.class);
            assertThat(modelCalls.get()).isOne();
            assertThat(tools.get()).isZero();
        }
    }

    @Test void unavailableNeverCallsProvider(){
        assertThatThrownBy(()->runtime.run(json.createArrayNode(),(operation,body)->{
            throw new AssertionError("unexpected call");
        },step->{})).isInstanceOf(IllegalStateException.class);
    }

    private ObjectNode message(String tool,String args){
        var m=json.createObjectNode();
        m.putArray("tool_calls").addObject().put("id","test").put("type","function")
                .putObject("function").put("name",tool).put("arguments",args);
        return m;
    }

    @Test void noUnapprovedTool(){
        var exchange=runtime.new Exchange(json.createArrayNode(),json.createArrayNode().add("get_weather"),
                (op,b)->message("shell","{}"),s->{});
        assertThatThrownBy(()->exchange.model(json.createObjectNode().set("observed",json.createArrayNode())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test void noArbitraryFetchOrReplay()throws Exception{
        var n=new AtomicInteger();
        String url="{\"url\":\"https://example.org\"}";
        var exchange=runtime.new Exchange(json.createArrayNode(),json.createArrayNode().add("web_fetch"),
                (op,b)->{n.incrementAndGet();return message("web_fetch",url);},s->{});
        exchange.model(json.createObjectNode().set("observed",json.createArrayNode()));
        ObjectNode frame=json.createObjectNode().put("id","test").put("name","web_fetch");
        frame.set("args",json.readTree(url));
        assertThat(exchange.execute(frame).has("error")).isTrue();
        assertThatThrownBy(()->exchange.execute(frame)).isInstanceOf(RuntimeException.class);
        assertThat(n.get()).isEqualTo(1);
    }
}
