package io.llmmatrix.platform.diagnostics;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

class EvaluationReports020Test {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();

    private String report(String rows) {
        return "{\"schema\":2,\"started\":\"2026-12-29T05:03:17Z\",\"rows\":["+rows+"]}";
    }
    private String read(String data) throws Exception {
        Files.writeString(dir.resolve("eval019.json"),data);
        return new EvaluationReports(json,dir).read().getFirst().toString();
    }

    @Test void missingAndInvalidAreIndependent() throws Exception {
        assertThat(read(report("").replace(":2,",":1,"))).contains("invalid");
        assertThat(new EvaluationReports(json,dir).read().getLast().path("status").asText()).isEqualTo("missing");
        assertThat(read(report("")+"private")).contains("invalid").doesNotContain("private");
        assertThat(read("a".repeat(131073))).contains("invalid");
    }

    @Test void failureIsRedacted() throws Exception {
        var row = """
            {"engine":"java","case":"followup","error":"private","passed":false,"question":"private"}
            """;
        assertThat(read(report(row))).contains("failed","partial").doesNotContain("private","question");
        assertThat(read(report(row+","+row))).contains("invalid");
    }

    @Test void projectsKnownMetadataOnly() throws Exception {
        var row = """
            {"engine":"dsh","case":"clarify","passed":true,"selection":false,"dispatch":true,"same_model":true,
             "complete":true,"tools":[],"proposed":["get_weather"],"success":[],"input":null,"output":0,
             "checks":{"asks_place":true,"private":true},"cookie":"private"}
            """;
        assertThat(read(report(row))).contains("partial","get_weather","asks_place","\"output\":0")
                .doesNotContain("input","private","cookie");
        assertThat(read(report(row.replace("get_weather","private")))).contains("invalid").doesNotContain("private");
        assertThat(read(report(row.replace("\"success\":[]","\"success\":[true]")))).contains("invalid");
    }
}
