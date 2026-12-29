package io.llmmatrix.platform.diagnostics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/** Allow only known diagnostic fields even if an older or external writer persisted more. */
public final class DiagnosticProjection {
    private DiagnosticProjection() {}

    public static ObjectNode safe(JsonNode source) {
        var out = JsonNodeFactory.instance.objectNode();
        for (var key : Set.of("images","definitions","argumentCount","items")) number(source,out,key);
        label(source,out,"finish",Set.of("stop","tool_calls","length","content_filter","error"));
        label(source,out,"transport",Set.of("MCP","HTTP"));
        label(source,out,"result",Set.of("array","object","scalar"));
        label(source,out,"size",Set.of("<1 KiB","1–8 KiB","≥8 KiB"));
        if (source.path("roles").isArray()) {
            var roles = out.putArray("roles");
            var known = Set.of("user","assistant","tool","system");
            for (var role : source.path("roles")) roles.add(known.contains(role.asText()) ? role.asText() : "unknown");
        }
        if (source.path("arguments").isObject()) {
            var args = out.putObject("arguments");
            for (var key : Set.of("city","date","query","url"))
                label(source.path("arguments"),args,key,Set.of("string","boolean","number","other"));
        }
        if (source.path("steps").isArray()) {
            var steps = out.putArray("steps");
            for (var step : source.path("steps")) {
                if (!Set.of("initialize","tools/call","POST").contains(step.path("operation").asText())) continue;
                var entry = steps.addObject().put("operation",step.path("operation").asText());
                label(step,entry,"status",Set.of("SUCCESS","FAILED"));
                number(step,entry,"ms");
            }
        }
        return out;
    }

    private static void number(JsonNode from, ObjectNode to, String key) {
        var n = from.path(key);
        if (n.isIntegralNumber() && n.canConvertToLong() && n.longValue() >= 0) to.put(key,n.longValue());
    }

    private static void label(JsonNode from, ObjectNode to, String key, Set<String> allowed) {
        var value = from.path(key).asText();
        if (allowed.contains(value)) to.put(key,value);
    }
}
