package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.ingest.AdminDocuments.Accepted;
import io.llmmatrix.platform.ingest.AdminDocuments.Chunk;
import io.llmmatrix.platform.ingest.AdminDocuments.Detail;
import io.llmmatrix.platform.ingest.AdminDocuments.Document;
import io.llmmatrix.platform.ingest.AdminDocuments.Job;
import io.llmmatrix.platform.ingest.AdminDocuments.Page;
import io.llmmatrix.platform.ingest.AdminDocuments.State;
import io.llmmatrix.platform.ingest.AdminDocuments.Status;
import io.llmmatrix.platform.ingest.IngestionMapper.BaseRow;
import io.llmmatrix.platform.ingest.IngestionMapper.DocumentLock;
import io.llmmatrix.platform.ingest.IngestionMapper.JobRow;
import io.llmmatrix.platform.ingest.IngestionMapper.Summary;
import io.llmmatrix.platform.ingest.IngestionMapper.Target;
import io.llmmatrix.platform.ingest.IngestionMapper.Work;
import io.llmmatrix.platform.ingest.MarkdownSplitter.Piece;
import io.llmmatrix.platform.ingest.UploadValidator.UploadInput;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IngestionService {
    private static final String ADMIN = "LOCAL_ADMIN";
    private static final String WORKER = "INGESTION_WORKER";
    private final IngestionMapper mapper;
    private final ChunkStore chunks;

    public IngestionService(IngestionMapper mapper, ChunkStore chunks) {
        this.mapper = mapper;
        this.chunks = chunks;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Accepted upload(UploadInput input, boolean reimport, String requestId) {
        return upload(null, input, reimport, requestId);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Accepted upload(String requestedBaseId, UploadInput input, boolean reimport, String requestId) {
        BaseRow base = requireBase(mapper.lockBase(requestedBaseId));
        checkEnabled(base);
        String baseId = base.baseId();
        String fingerprint = fingerprint(input);
        mapper.insertDocument(id(), baseId, input.sourceUrl(), input.platform(), input.appliesTo());
        DocumentLock document = mapper.lockByKey(baseId, input.sourceUrl(), input.platform(), input.appliesTo());
        String documentId = document.documentId();
        Target latest = mapper.latest(documentId);
        if (document.offline() && !reimport) {
            audit(documentId, latest == null ? null : latest.versionId(), requestId, "IMPORT", ADMIN, "REJECTED");
            throw conflict("文档已下架，请显式重新导入");
        }
        if (latest != null && latest.expectedRevision() == document.revision()
                && latest.fingerprint().equals(fingerprint)) {
            return new Accepted(toJob(documentId, latest), false);
        }

        long revision = document.revision();
        int versionNumber = 1;
        if (latest != null) {
            mapper.supersede(documentId);
            mapper.bumpRevision(documentId);
            revision++;
            versionNumber = latest.versionNo() + 1;
        }
        String versionId = id();
        String jobId = id();
        mapper.insertVersion(versionId, documentId, versionNumber, input.title(), input.rawContent(), fingerprint,
                MarkdownSplitter.PROFILE);
        mapper.enqueue(jobId, versionId, 1, revision);
        audit(documentId, versionId, requestId, document.offline() ? "REIMPORT" : "IMPORT", ADMIN, "SUCCESS");
        return new Accepted(new Job(jobId, documentId, versionId, Status.PENDING, null), true);
    }

    public void requireEnabledBase(String requestedBaseId) {
        checkEnabled(requireBase(mapper.base(requestedBaseId)));
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Accepted retry(String requestedBaseId, String jobId, String requestId) {
        BaseRow base = requireBase(mapper.lockBase(requestedBaseId));
        String baseId = base.baseId();
        JobRow requested = requireJob(baseId, jobId);
        checkEnabled(base);
        DocumentLock document = mapper.lockById(baseId, requested.documentId());
        JobRow original = requireJob(baseId, jobId);
        Target target = mapper.latest(document.documentId());
        if (!original.status().equals(Status.FAILED.name()) || !original.versionId().equals(target.versionId())
                || original.expectedRevision() != document.revision()) {
            audit(document.documentId(), original.versionId(), requestId, "RETRY", ADMIN, "REJECTED");
            throw conflict("仅可重试当前目标版本的失败任务");
        }
        Target successor = mapper.successor(original.versionId(), original.attempt());
        if (successor != null) {
            return new Accepted(toJob(document.documentId(), successor), false);
        }
        if (!MarkdownSplitter.PROFILE.equals(target.processing())) {
            audit(document.documentId(), original.versionId(), requestId, "RETRY", ADMIN, "REJECTED");
            throw conflict("处理配置已变化，请重新上传文档");
        }
        String retryId = id();
        mapper.enqueue(retryId, original.versionId(), original.attempt() + 1, document.revision());
        audit(document.documentId(), original.versionId(), requestId, "RETRY", ADMIN, "SUCCESS");
        return new Accepted(new Job(retryId, document.documentId(), original.versionId(), Status.PENDING, null), true);
    }

    @Transactional
    public Document offline(String requestedBaseId, String documentId, String requestId) {
        BaseRow base = requireBase(mapper.lockBase(requestedBaseId));
        DocumentLock document = mapper.lockById(base.baseId(), documentId);
        if (document == null) {
            throw notFound();
        }
        checkEnabled(base);
        Target target = mapper.latest(documentId);
        if (!document.offline() || target != null && target.expectedRevision() == document.revision()) {
            mapper.offline(documentId);
            mapper.supersede(documentId);
            audit(documentId, document.activeVersionId(), requestId, "OFFLINE", ADMIN, "SUCCESS");
        }
        return toDocument(requireDocument(base.baseId(), documentId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Document> documents(String requestedBaseId, int page, int size) {
        long offset = offset(page, size);
        String baseId = requireBase(mapper.base(requestedBaseId)).baseId();
        List<Document> items = mapper.documents(baseId, size, offset).stream().map(IngestionService::toDocument).toList();
        return new Page<>(items, mapper.countDocuments(baseId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(String requestedBaseId, String documentId) {
        String baseId = requireBase(mapper.base(requestedBaseId)).baseId();
        Document document = toDocument(requireDocument(baseId, documentId));
        String raw = document.activeVersionId() == null ? null : mapper.rawContent(document.activeVersionId());
        return new Detail(document, raw);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Chunk> chunks(String requestedBaseId, String documentId, int page, int size) {
        long offset = offset(page, size);
        String baseId = requireBase(mapper.base(requestedBaseId)).baseId();
        Document document = toDocument(requireDocument(baseId, documentId));
        if (document.activeVersionId() == null) {
            return new Page<>(List.of(), 0);
        }
        return chunks.page(baseId, document.activeVersionId(), document.title(), document.sourceUrl(), size, offset);
    }

    public Job job(String requestedBaseId, String jobId) {
        String baseId = requireBase(mapper.base(requestedBaseId)).baseId();
        JobRow row = requireJob(baseId, jobId);
        return new Job(jobId, row.documentId(), row.versionId(), Status.valueOf(row.status()), row.errorCode());
    }

    @Transactional
    public String claim() {
        return mapper.claim();
    }

    @Transactional
    public void publish(String jobId, Work work, List<Piece> pieces, List<float[]> vectors, String digest) {
        // Use the same base -> document lock order as administrative writes.
        BaseRow base = mapper.lockPublicationBase(work.baseId());
        if (base == null || !base.enabled()) {
            throw new MarkdownSplitter.SplitFailure("BASE_DISABLED");
        }
        DocumentLock document = mapper.lockById(work.baseId(), work.documentId());
        Target latest = document == null ? null : mapper.latest(document.documentId());
        if (document == null || document.revision() != work.revision() || latest == null
                || !latest.jobId().equals(jobId) || !latest.versionId().equals(work.versionId())
                || !Status.PUBLISHING.name().equals(latest.status())) {
            mapper.transition(jobId, Status.PUBLISHING.name(), Status.SUPERSEDED.name(), null);
            return;
        }
        if (mapper.bindEmbeddingProfile(work.baseId(), digest, MarkdownSplitter.PROFILE) != 1) {
            throw new MarkdownSplitter.SplitFailure("EMBEDDING_PROFILE_CHANGED");
        }
        chunks.insert(work.versionId(), pieces, vectors);
        if (mapper.publish(work.documentId(), work.versionId(), work.revision()) != 1
                || mapper.transition(jobId, Status.PUBLISHING.name(), Status.SUCCEEDED.name(), null) != 1) {
            throw new IllegalStateException("Target changed during locked publication");
        }
        audit(work.documentId(), work.versionId(), work.requestId(), "PUBLISH", WORKER, "SUCCESS");
    }

    @Transactional
    public void fail(String jobId, Work work, String code) {
        if (work != null) {
            // The document row is always acquired before the job row in write transactions.
            mapper.lockById(work.baseId(), work.documentId());
        }
        if (mapper.fail(jobId, code) == 1 && work != null) {
            audit(work.documentId(), work.versionId(), work.requestId(), "PROCESS", WORKER, "FAILED");
        }
    }

    private static BaseRow requireBase(BaseRow row) {
        if (row == null) {
            throw new ApiException(404, "NOT_FOUND", "知识库不存在");
        }
        return row;
    }

    private static void checkEnabled(BaseRow base) {
        if (!base.enabled()) {
            throw conflict("知识库未启用");
        }
    }

    private Summary requireDocument(String baseId, String id) {
        Summary row = mapper.document(baseId, id);
        if (row == null) {
            throw notFound();
        }
        return row;
    }

    private JobRow requireJob(String baseId, String id) {
        JobRow row = mapper.job(baseId, id);
        if (row == null) {
            throw notFound();
        }
        return row;
    }

    private void audit(String documentId, String versionId, String requestId, String action,
                       String entrypoint, String result) {
        mapper.audit(id(), documentId, versionId, requestId, action, entrypoint, result);
    }

    private static long offset(int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw new ApiException(400, "INVALID_REQUEST", "page 至少为 1，size 须在 1 到 100 之间");
        }
        return (page - 1L) * size;
    }

    private static Document toDocument(Summary row) {
        State state = row.offline() ? State.OFFLINE : row.activeVersionId() == null ? State.INACTIVE : State.ACTIVE;
        Job job = new Job(row.jobId(), row.documentId(), row.versionId(), Status.valueOf(row.status()), row.errorCode());
        return new Document(row.documentId(), row.title(), row.sourceUrl(), row.platform(), row.appliesTo(), state,
                row.activeVersionId(), job, row.baseId());
    }

    private static Job toJob(String documentId, Target row) {
        return new Job(row.jobId(), documentId, row.versionId(), Status.valueOf(row.status()), row.errorCode());
    }

    private static String fingerprint(UploadInput input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : List.of(input.title(), input.sourceUrl(), input.platform(), input.appliesTo(),
                    MarkdownSplitter.PROFILE, input.rawContent())) {
                digest.update(field.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static ApiException conflict(String message) {
        return new ApiException(409, "STATE_CONFLICT", message);
    }

    private static ApiException notFound() {
        return new ApiException(404, "NOT_FOUND", "文档或任务不存在");
    }
}
