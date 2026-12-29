package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.ingest.AdminDocuments.Accepted;
import io.llmmatrix.platform.ingest.AdminDocuments.Chunk;
import io.llmmatrix.platform.ingest.AdminDocuments.Detail;
import io.llmmatrix.platform.ingest.AdminDocuments.Document;
import io.llmmatrix.platform.ingest.AdminDocuments.Job;
import io.llmmatrix.platform.ingest.AdminDocuments.Page;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api/admin")
public class DocumentsController {
    private static final Set<String> UPLOAD_FIELDS = Set.of("title", "sourceUrl", "platform", "appliesTo", "reimport", "baseId");
    private final IngestionService ingestion;
    private final UploadValidator validator;

    public DocumentsController(IngestionService ingestion, UploadValidator validator) {
        this.ingestion = ingestion;
        this.validator = validator;
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Job> upload(@RequestParam("title") String title, @RequestParam("sourceUrl") String sourceUrl,
                                      @RequestParam("file") MultipartFile file,
                                      @RequestParam(name = "platform", required = false) String platform,
                                      @RequestParam(name = "appliesTo", required = false) String appliesTo,
                                      @RequestParam(name = "reimport", required = false) String reimport,
                                      @RequestParam(name = "baseId", required = false) String baseId,
                                      MultipartHttpServletRequest request) {
        if (request.getMultiFileMap().size() != 1 || request.getFiles("file").size() != 1
                || request.getParameterMap().entrySet().stream()
                        .anyMatch(field -> !UPLOAD_FIELDS.contains(field.getKey()) || field.getValue().length != 1)) {
            throw new ApiException(400, "INVALID_REQUEST", "每次只能上传一个文件，上传字段不得重复");
        }
        if (reimport != null && !reimport.equals("true") && !reimport.equals("false")) {
            throw new ApiException(400, "INVALID_REQUEST", "reimport 须为 true 或 false");
        }
        var input = validator.validate(file, title, sourceUrl, platform, appliesTo);
        return response(ingestion.upload(parseBaseId(baseId), input, Boolean.parseBoolean(reimport),
                RequestContext.requestId()));
    }

    @GetMapping("/documents")
    public Page<Document> documents(@RequestParam(name = "page", defaultValue = "1") int page,
                                    @RequestParam(name = "size", defaultValue = "20") int size,
                                    @RequestParam(name = "baseId", required = false) String baseId) {
        return ingestion.documents(parseBaseId(baseId), page, size);
    }

    @GetMapping("/documents/{id}")
    public Detail detail(@PathVariable("id") String id,
                         @RequestParam(name = "baseId", required = false) String baseId) {
        return ingestion.detail(parseBaseId(baseId), parseId(id));
    }

    @GetMapping("/documents/{id}/chunks")
    public Page<Chunk> chunks(@PathVariable("id") String id,
                              @RequestParam(name = "page", defaultValue = "1") int page,
                              @RequestParam(name = "size", defaultValue = "20") int size,
                              @RequestParam(name = "baseId", required = false) String baseId) {
        return ingestion.chunks(parseBaseId(baseId), parseId(id), page, size);
    }

    @PostMapping("/documents/{id}/offline")
    public Document offline(@PathVariable("id") String id,
                            @RequestParam(name = "baseId", required = false) String baseId) {
        return ingestion.offline(parseBaseId(baseId), parseId(id), RequestContext.requestId());
    }

    @GetMapping("/jobs/{id}")
    public Job job(@PathVariable("id") String id,
                   @RequestParam(name = "baseId", required = false) String baseId) {
        return ingestion.job(parseBaseId(baseId), parseId(id));
    }

    @PostMapping("/jobs/{id}/retry")
    public ResponseEntity<Job> retry(@PathVariable("id") String id,
                                     @RequestParam(name = "baseId", required = false) String baseId) {
        return response(ingestion.retry(parseBaseId(baseId), parseId(id), RequestContext.requestId()));
    }

    private static ResponseEntity<Job> response(Accepted job) {
        return ResponseEntity.status(job.created() ? 202 : 200).body(job.job());
    }

    private static String parseId(String id) {
        String normalized = normalizedUuid(id);
        if (normalized == null) {
            throw new ApiException(404, "NOT_FOUND", "文档或任务不存在");
        }
        return normalized;
    }

    private static String parseBaseId(String id) {
        if (id == null) {
            return null;
        }
        String normalized = normalizedUuid(id);
        if (normalized == null) {
            throw new ApiException(400, "INVALID_REQUEST", "baseId 须为 UUID");
        }
        return normalized;
    }

    private static String normalizedUuid(String id) {
        try {
            String normalized = UUID.fromString(id).toString();
            return normalized.equalsIgnoreCase(id) ? normalized : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
