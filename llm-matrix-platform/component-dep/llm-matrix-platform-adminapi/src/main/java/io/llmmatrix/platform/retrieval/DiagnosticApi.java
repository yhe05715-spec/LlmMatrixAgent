package io.llmmatrix.platform.retrieval;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import java.util.stream.IntStream;
import org.springframework.web.bind.annotation.*;

@RestController
public class DiagnosticApi {
    private final SearchService search;
    public DiagnosticApi(SearchService search) { this.search=search; }
    public record Query(@NotBlank String query, @NotNull SearchService.Mode mode, Integer topK, JsonNode baseIds) {}
    public record Match(@JsonUnwrapped SearchService.Evidence evidence, Double distance,
            List<String> matchedIds, Integer vectorRank, Integer identifierRank, double rrf, int rank, String reason) {}

    @PostMapping("/api/admin/retrieval-tests")
    public Object diagnose(@Valid @RequestBody Query q) {
        var r=search.diagnose(q.query(), q.topK(), q.mode(), BaseSelection.parse(q.baseIds()));
        var items=IntStream.range(0,r.hits().size()).mapToObj(i->{
            var h=r.hits().get(i);
            return new Match(h.hit().evidence(),h.hit().distance(),h.hit().matched(),h.vectorRank(),h.identifierRank(),
                    h.score(),i+1,h.vectorRank()==null?"标识符匹配":h.identifierRank()==null?"语义召回":"双路命中");
        }).toList();
        return Map.of("items",items,"latencyMs",r.latencyMs(),"stageMs",r.stageMs());
    }
}
