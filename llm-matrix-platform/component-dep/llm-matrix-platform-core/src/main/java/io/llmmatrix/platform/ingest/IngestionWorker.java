package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.ingest.AdminDocuments.Status;
import io.llmmatrix.platform.ingest.IngestionMapper.Work;
import io.llmmatrix.platform.ingest.MarkdownSplitter.Piece;
import io.llmmatrix.platform.ingest.MarkdownSplitter.SplitFailure;
import io.llmmatrix.platform.model.ModelService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "matrix.ingestion.enabled", havingValue = "true", matchIfMissing = true)
public class IngestionWorker {
    private static final Logger LOG = LoggerFactory.getLogger(IngestionWorker.class);
    private static final int EMBEDDING_BATCH_SIZE = 16;
    private final IngestionMapper mapper;
    private final IngestionService ingestion;
    private final MarkdownSplitter splitter;
    private final ModelService model;
    private volatile boolean ready;
    private Failure undeliveredFailure;

    public IngestionWorker(IngestionMapper mapper, IngestionService ingestion, MarkdownSplitter splitter,
                           ModelService model) {
        this.mapper = mapper;
        this.ingestion = ingestion;
        this.splitter = splitter;
        this.model = model;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        mapper.recoverInterrupted();
        ready = true;
    }

    @Scheduled(fixedDelayString = "${matrix.ingestion.poll-ms:750}")
    public void poll() {
        if (!ready) {
            return;
        }
        try {
            reportFailure();
            String jobId = ingestion.claim();
            if (jobId != null) {
                process(jobId);
                reportFailure();
            }
        } catch (RuntimeException databaseUnavailable) {
            // Pending claims remain durable, and the worker retries delivery of a failed claim on the next poll.
            LOG.warn("入库队列暂不可用");
        }
    }

    private void process(String jobId) {
        Work work = null;
        try {
            work = mapper.work(jobId);
            if (work == null) {
                advance(jobId, Status.PARSING, Status.SUPERSEDED);
                return;
            }
            RequestContext.start(work.requestId(), work.requestId(), RequestContext.Caller.LOCAL_ADMIN);
            if (!MarkdownSplitter.PROFILE.equals(work.processing())) {
                throw new SplitFailure("PROCESSING_PROFILE_CHANGED");
            }
            List<Piece> pieces = splitter.split(work.title(), work.rawContent());
            if (!advance(jobId, Status.PARSING, Status.EMBEDDING)) {
                return;
            }
            String digest = model.profile();
            if (digest == null || digest.isBlank() || work.baseDigest() != null && !work.baseDigest().equals(digest)) {
                throw new SplitFailure("EMBEDDING_PROFILE_CHANGED");
            }
            List<float[]> vectors = embed(work.baseId(), jobId, pieces, digest);
            if (vectors != null && advance(jobId, Status.EMBEDDING, Status.PUBLISHING)) {
                ingestion.publish(jobId, work, pieces, vectors, digest);
            }
        } catch (SplitFailure failure) {
            undeliveredFailure = new Failure(jobId, work, failure.getMessage());
        } catch (ApiException modelFailure) {
            undeliveredFailure = new Failure(jobId, work, "EMBEDDING_UNAVAILABLE");
        } catch (RuntimeException failed) {
            undeliveredFailure = new Failure(jobId, work, "PROCESSING_FAILED");
        } finally {
            RequestContext.clear();
        }
    }

    private List<float[]> embed(String baseId, String jobId, List<Piece> pieces, String digest) {
        List<float[]> vectors = new ArrayList<>(pieces.size());
        UUID jobUuid = UUID.fromString(jobId);
        for (int start = 0; start < pieces.size(); start += EMBEDDING_BATCH_SIZE) {
            IngestionMapper.JobRow current = mapper.job(baseId, jobId);
            if (current == null || !Status.EMBEDDING.name().equals(current.status())) {
                return null;
            }
            int end = Math.min(pieces.size(), start + EMBEDDING_BATCH_SIZE);
            List<String> texts = pieces.subList(start, end).stream().map(Piece::embeddingText).toList();
            List<float[]> batch = model.embed(texts, jobUuid, digest);
            if (batch == null || batch.size() != texts.size() || batch.stream().anyMatch(vector -> !valid(vector))) {
                throw new SplitFailure("INVALID_EMBEDDING");
            }
            vectors.addAll(batch);
        }
        return vectors;
    }

    private static boolean valid(float[] vector) {
        if (vector == null || vector.length != ModelService.DIMENSIONS) {
            return false;
        }
        double squaredNorm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                return false;
            }
            squaredNorm += (double) value * value;
        }
        return squaredNorm > 0;
    }

    private boolean advance(String id, Status from, Status to) {
        return mapper.transition(id, from.name(), to.name(), null) == 1;
    }

    private void reportFailure() {
        if (undeliveredFailure != null) {
            Failure failure = undeliveredFailure;
            ingestion.fail(failure.jobId(), failure.work(), failure.code());
            undeliveredFailure = null;
            LOG.info("入库任务处理失败 jobId={} code={}", failure.jobId(), failure.code());
        }
    }

    private record Failure(String jobId, Work work, String code) {
    }
}
