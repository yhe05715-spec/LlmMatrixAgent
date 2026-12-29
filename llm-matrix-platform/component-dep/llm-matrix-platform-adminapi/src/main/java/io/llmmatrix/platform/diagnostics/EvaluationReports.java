package io.llmmatrix.platform.diagnostics;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A local report is untrusted. Only project the fields used by the evaluation tab. */
final class EvaluationReports {
    private static final int MAX_BYTES = 128 * 1024;
    private static final Set<String> TOOLS = Set.of("web_search","web_fetch","get_weather","other");
    private static final Set<String> CHECKS = Set.of("translation","asks_place","no_forecast","city",
            "tomorrow","temperatures","continuity","official_citation","version","loads","read_only");
    private final ObjectMapper mapper;
    private final Path directory;

    EvaluationReports(ObjectMapper mapper, Path directory) {
        this.mapper = mapper;
        this.directory = directory;
    }

    List<ObjectNode> read() {
        return List.of(read("baseline","eval019.json",List.of("translate","clarify","followup","research")),
                read("weather","eval019-weather.json",List.of("clarify","followup")));
    }

    private ObjectNode read(String id, String name, List<String> cases) {
        var file = directory.resolve(name);
        var summary = mapper.createObjectNode().put("id",id);
        try {
            require(!Files.isSymbolicLink(directory));
            if (Files.notExists(file,LinkOption.NOFOLLOW_LINKS)) return summary.put("status","missing");
            require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS));
            try (var input = Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = input.readNBytes(MAX_BYTES+1);
                require(bytes.length <= MAX_BYTES);
                JsonNode raw = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
                require(raw.path("schema").isIntegralNumber() && raw.path("schema").longValue()==2);
                if (raw.has("cases")) require(raw.path("cases").equals(mapper.valueToTree(cases)));
                var started = Instant.parse(raw.path("started").asText());
                var source = raw.path("rows");
                require(source.isArray() && source.size()<=cases.size()*2);
                var seen = new HashSet<String>();
                var rows = mapper.createArrayNode();
                for (var record : source) {
                    String engine=record.path("engine").asText(), task=record.path("case").asText();
                    require(Set.of("java","dsh").contains(engine) && cases.contains(task) && seen.add(engine+"/"+task));
                    rows.add(project(record,engine,task));
                }
                summary.put("started",started.toString());
                summary.set("cases",mapper.valueToTree(cases));
                summary.set("rows",rows);
                return summary.put("status",rows.size()==cases.size()*2?"ready":"partial");
            }
        } catch (IOException | RuntimeException invalid) {
            return mapper.createObjectNode().put("id",id).put("status","invalid");
        }
    }

    private ObjectNode project(JsonNode raw,String engine,String task) {
        var row=mapper.createObjectNode().put("engine",engine).put("case",task);
        if (raw.hasNonNull("trace")) {
            String value=raw.path("trace").asText();
            require(UUID.fromString(value).toString().equals(value));
            row.put("trace",value);
        }
        for (String key : List.of("rounds","input","output","ms")) {
            if (!raw.hasNonNull(key)) continue;
            var value=raw.path(key);
            require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue()>=0);
            row.put(key,value.intValue());
        }
        require(raw.path("passed").isBoolean());
        if (raw.has("error")) {
            require(!raw.path("passed").booleanValue());
            return row.put("passed",false).put("error","failed");
        }
        for (String key : List.of("passed","complete","selection","dispatch","same_model")) {
            if (key.equals("selection") && !raw.hasNonNull(key)) continue;
            require(raw.path(key).isBoolean());
            row.put(key,raw.path(key).booleanValue());
        }
        require(raw.path("checks").isObject());
        var checks=row.putObject("checks");
        for (var key : CHECKS) {
            if (!raw.path("checks").has(key)) continue;
            require(raw.path("checks").path(key).isBoolean());
            checks.put(key,raw.path("checks").path(key).booleanValue());
        }
        for (var key : List.of("tools","proposed","success")) {
            if (key.equals("proposed") && !raw.hasNonNull(key)) continue;
            var items=raw.path(key);
            require(items.isArray() && items.size()<=32);
            var values=row.putArray(key);
            for (var item : items) {
                if (key.equals("success")) {
                    require(item.isBoolean());
                    values.add(item.booleanValue());
                } else {
                    require(TOOLS.contains(item.asText()));
                    values.add(item.asText());
                }
            }
        }
        require(row.path("tools").size()==row.path("success").size());
        return row;
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalArgumentException("Invalid report");
    }
}
