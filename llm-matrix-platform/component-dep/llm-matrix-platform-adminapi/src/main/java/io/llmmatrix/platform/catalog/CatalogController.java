package io.llmmatrix.platform.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.catalog.CatalogService.Application;
import io.llmmatrix.platform.catalog.CatalogService.Base;
import io.llmmatrix.platform.catalog.CatalogService.BaseStatus;
import io.llmmatrix.platform.catalog.CatalogService.Bindings;
import io.llmmatrix.platform.catalog.CatalogService.EditBase;
import io.llmmatrix.platform.catalog.CatalogService.NewBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class CatalogController {
    private final CatalogService catalog;

    private final ApplicationCredentials credentials;

    public CatalogController(CatalogService catalog, ApplicationCredentials credentials) {
        this.catalog = catalog;
        this.credentials = credentials;
    }

    @GetMapping("/bases")
    public List<Base> listBases() {
        return catalog.listBases();
    }

    @PostMapping(path = "/bases", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Base createBase(@RequestBody JsonNode body) {
        validateFields(body, "code", "name", "description");
        var input = new NewBase(text(body, "code"), text(body, "name"), text(body, "description"));
        return catalog.createBase(input, RequestContext.requestId());
    }

    @PutMapping(path = "/bases/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Base editBase(@PathVariable("id") String id, @RequestBody JsonNode body) {
        validateFields(body, "name", "description", "status", "revision");
        var input = new EditBase(text(body, "name"), text(body, "description"),
                BaseStatus.valueOf(text(body, "status")), revision(body));
        return catalog.editBase(uuid(id), input, RequestContext.requestId());
    }

    @GetMapping("/applications")
    public List<Application> listApplications() {
        return catalog.listApplications();
    }

    @PostMapping(path = "/applications", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Application createApplication(@RequestBody JsonNode body) {
        validateFields(body, "code", "name");
        return catalog.createApplication(new CatalogService.NewApplication(text(body, "code"), text(body, "name")),
                RequestContext.requestId());
    }

    @PutMapping(path = "/applications/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Application setApplicationStatus(@PathVariable("id") String id, @RequestBody JsonNode body) {
        validateFields(body, "revision", "enabled");
        if (!body.get("enabled").isBoolean()) throw invalid("enabled 须为布尔值");
        return catalog.setApplicationStatus(uuid(id), new CatalogService.ApplicationStatus(revision(body),
                body.get("enabled").booleanValue()), RequestContext.requestId());
    }

    @GetMapping("/applications/{id}/credentials")
    public ResponseEntity<List<ApplicationCredentials.Credential>> listCredentials(@PathVariable("id") String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(credentials.list(uuid(id)));
    }

    @PostMapping(path = "/applications/{id}/credentials", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApplicationCredentials.Issued> issueCredential(@PathVariable("id") String id,
            @RequestBody JsonNode body) {
        validateFields(body, "label");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(credentials.issue(uuid(id), text(body, "label"), RequestContext.requestId()));
    }

    @PostMapping("/applications/{id}/credentials/{credential}/rotate")
    public ResponseEntity<ApplicationCredentials.Issued> rotateCredential(@PathVariable("id") String id,
            @PathVariable("credential") String credential) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(credentials.rotate(uuid(id), uuid(credential), RequestContext.requestId()));
    }

    @PostMapping("/applications/{id}/credentials/{credential}/revoke")
    public ResponseEntity<ApplicationCredentials.Credential> revokeCredential(@PathVariable("id") String id,
            @PathVariable("credential") String credential) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(credentials.revoke(uuid(id), uuid(credential), RequestContext.requestId()));
    }

    @PutMapping(path = "/applications/{id}/bases", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Application replaceBindings(@PathVariable("id") String id, @RequestBody JsonNode body) {
        validateFields(body, "revision", "baseIds");
        var ids = body.get("baseIds");
        if (!ids.isArray()) {
            throw invalid("baseIds 须为知识库 ID 数组");
        }
        List<UUID> baseIds = new ArrayList<>();
        for (JsonNode value : ids) {
            baseIds.add(uuid(value.textValue()));
        }
        return catalog.replaceBindings(uuid(id), new Bindings(revision(body), baseIds), RequestContext.requestId());
    }

    private static void validateFields(JsonNode body, String... fields) {
        if (!body.isObject() || body.size() != fields.length) {
            throw invalid("请求字段与接口定义不符");
        }
        for (String field : fields) {
            if (!body.hasNonNull(field)) {
                throw invalid("缺少字段 " + field);
            }
        }
    }

    private static String text(JsonNode body, String field) {
        var value = body.get(field);
        if (!value.isTextual()) {
            throw invalid(field + " 须为字符串");
        }
        return value.textValue();
    }

    private static long revision(JsonNode body) {
        var value = body.get("revision");
        if (!value.isIntegralNumber() || !value.canConvertToLong()) {
            throw invalid("revision 须为正整数");
        }
        return value.longValue();
    }

    private static UUID uuid(String value) {
        if (value != null && value.length() == 36) {
            try {
                UUID id = UUID.fromString(value);
                if (id.toString().equalsIgnoreCase(value)) {
                    return id;
                }
            } catch (IllegalArgumentException invalid) {
                // Return the same error for all malformed IDs.
            }
        }
        throw invalid("ID 须为 UUID");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "INVALID_REQUEST", message);
    }
}
