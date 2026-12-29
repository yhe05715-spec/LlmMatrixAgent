package io.llmmatrix.platform.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import io.llmmatrix.platform.api.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class RetrievalApi {
    private final SearchService service;
    public RetrievalApi(SearchService service) { this.service=service; }
    public record Query(@NotBlank String query, Integer topK, String platform, String appliesTo, JsonNode baseIds) {}
    public record Pair(@NotNull UUID chunkId, @NotNull UUID versionId) {}
    public record Check(@NotEmpty @Size(max=10) List<@NotNull @Valid Pair> items) {}

    @org.springframework.beans.factory.annotation.Autowired
    private HarnessStore harness;

    @PostMapping("/harness")
    public Object harness(@RequestBody HarnessStore.Command command) {
        return harness.execute(command);
    }

    @PostMapping("/retrievals")
    public Object retrieve(@Valid @RequestBody Query q) {
        var r = service.retrieve(q.query(), q.platform(), q.appliesTo(), q.topK(), BaseSelection.parse(q.baseIds()));
        return Map.of("items",r.hits().stream().map(x->x.hit().evidence()).toList(),"gate",r.gate(),"reason",r.reason());
    }

    @PostMapping("/evidence/check")
    public Object check(@Valid @RequestBody Check check) {
        var pairs = new HashMap<UUID,UUID>();
        for (Pair p:check.items()) {
            if (pairs.put(p.chunkId(),p.versionId()) != null)
                throw new ApiException(400,"INVALID_REQUEST","证据编号不可重复");
        }
        return Map.of("valid",service.valid(pairs));
    }
}
