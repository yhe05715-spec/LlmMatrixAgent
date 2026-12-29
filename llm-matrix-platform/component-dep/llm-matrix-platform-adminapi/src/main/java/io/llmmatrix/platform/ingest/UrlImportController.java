package io.llmmatrix.platform.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.ingest.AdminDocuments.Job;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class UrlImportController {
    private final UrlImportService imports;

    public UrlImportController(UrlImportService imports) {
        this.imports = imports;
    }

    @PostMapping(path = "/api/admin/imports/url", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Job> importPage(@RequestBody JsonNode body) {
        if (!body.isObject() || body.size() != 3 || !body.path("baseId").isTextual()
                || !body.path("url").isTextual() || !body.path("reimport").isBoolean()) {
            throw new ApiException(400, "INVALID_REQUEST", "请填写 baseId、url 和布尔值 reimport");
        }
        var result = imports.importPage(baseId(body.get("baseId").textValue()), body.get("url").textValue(),
                body.get("reimport").booleanValue(), RequestContext.requestId());
        return ResponseEntity.status(result.created() ? 202 : 200).body(result.job());
    }

    private static String baseId(String value) {
        try {
            String normalized = UUID.fromString(value).toString();
            if (normalized.equalsIgnoreCase(value)) {
                return normalized;
            }
        } catch (IllegalArgumentException invalid) {
            // Shortened or malformed identifiers cannot address any knowledge base.
        }
        throw new ApiException(400, "INVALID_REQUEST", "baseId 格式不正确");
    }
}
