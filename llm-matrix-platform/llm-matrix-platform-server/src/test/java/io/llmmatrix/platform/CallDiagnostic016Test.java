package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class CallDiagnostic016Test {
    final ObjectMapper json=new ObjectMapper();

    @Test void readProjectionRejectsUntrustedHistoricalFields() throws Exception {
        var stored = json.readTree("""
            {"roles":["user","private"],"arguments":{"city":"private","query":"string"},
             "steps":[{"operation":"initialize","ms":"private","error":"private"}],"content":"private"}
            """);
        assertThat(io.llmmatrix.platform.diagnostics.DiagnosticProjection.safe(stored).toString())
            .contains("user","unknown","initialize","query").doesNotContain("private","city","content");
    }
    @Test void missingUsageIsNotZero() {
        var usage = json.createObjectNode().put("reported",0).put("invalid",-1);
        assertThat(GeneralCloud.tokenCount(usage,"missing")).isNull();
        assertThat(GeneralCloud.tokenCount(usage,"invalid")).isNull();
        assertThat(GeneralCloud.tokenCount(usage,"reported")).isEqualTo(0);
    }
    @Test void modelDoesNotCopyContentOrUnexpectedLabels()throws Exception {
        var messages=json.readTree("""
           [{"role":"user","content":"private-text"},{"role":"private-role","content":[{"image":"private-data"}]}]
           """);
        var diagnostic=CallDiagnostic.model(messages,3);
        diagnostic.finish(json.readTree("""
          {"choices":[{"finish_reason":"private-string","message":{"reasoning_content":"private-data"}}]}
          """));
        assertThat(diagnostic.encode()).contains("unknown","user","error").doesNotContain("private");
    }
    @Test void toolArgumentsAndResultsAreShapesOnly()throws Exception{
        var privateData=json.readTree("""
          {"city":"private-city","private-field":"private-data","query":"private-query"}
          """);
        var diagnostic=CallDiagnostic.tool(privateData);
        diagnostic.result(privateData);
        assertThat(diagnostic.encode()).contains("city","string","items","query").doesNotContain("private");
    }
    @Test void failureReportsOnlyReachedOperations(){
        var d=CallDiagnostic.tool(json.createObjectNode());
        assertThatThrownBy(()->d.stage("MCP","initialize",()->{throw new IllegalStateException("private-host");}))
                .isInstanceOf(IllegalStateException.class);
        assertThat(d.encode()).contains("initialize","FAILED").doesNotContain("private-host","tools/call");
    }
}
