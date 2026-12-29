package io.llmmatrix.platform.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.ingest.AdminDocuments.State;
import io.llmmatrix.platform.ingest.AdminDocuments.Status;
import io.llmmatrix.platform.ingest.IngestionMapper.BaseRow;
import io.llmmatrix.platform.ingest.IngestionMapper.DocumentLock;
import io.llmmatrix.platform.ingest.IngestionMapper.JobRow;
import io.llmmatrix.platform.ingest.IngestionMapper.Summary;
import io.llmmatrix.platform.ingest.IngestionMapper.Target;
import io.llmmatrix.platform.ingest.IngestionMapper.Work;
import io.llmmatrix.platform.ingest.UploadValidator.UploadInput;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IngestionServiceTest {
    private static final String BASE = "base";
    private static final String DOC = "doc";
    private static final String VERSION = "version";
    private static final String JOB = "job";
    private final IngestionMapper mapper = mock(IngestionMapper.class);
    private final ChunkStore chunks = mock(ChunkStore.class);
    private final IngestionService service = new IngestionService(mapper, chunks);

    @org.junit.jupiter.api.BeforeEach
    void enableBase() {
        var enabled = new BaseRow(BASE, "ENABLED");
        when(mapper.base(null)).thenReturn(enabled);
        when(mapper.lockPublicationBase(BASE)).thenReturn(enabled);
        when(mapper.lockBase(null)).thenReturn(enabled);
    }

    @Test
    void supersededPublicationNeverWritesChunksOrChangesActivePointer() {
        var work = new Work(DOC, VERSION, 1, "标题", "原文", MarkdownSplitter.PROFILE, null, "request", BASE);
        when(mapper.lockById(BASE, DOC)).thenReturn(new DocumentLock(DOC, 2, null, true));
        when(mapper.latest(DOC)).thenReturn(target(JOB, 1, 1, Status.SUPERSEDED, "fingerprint"));

        service.publish(JOB, work, List.of(), List.of(), "digest");

        verify(mapper).transition(JOB, "PUBLISHING", "SUPERSEDED", null);
        verify(mapper, never()).publish(DOC, VERSION, 1);
        verifyNoInteractions(chunks);
    }

    @Test
    void oldFailedJobCannotBeRetriedAfterAnOfflineRevision() {
        when(mapper.job(BASE, JOB)).thenReturn(new JobRow(JOB, DOC, VERSION, "FAILED", "TEST_FAILURE", 1, 3));
        when(mapper.lockById(BASE, DOC)).thenReturn(new DocumentLock(DOC, 4, null, true));
        when(mapper.latest(DOC)).thenReturn(target(JOB, 1, 3, Status.FAILED, "fingerprint"));

        assertThatThrownBy(() -> service.retry(null, JOB, "request")).isInstanceOf(ApiException.class);
        verify(mapper, never()).enqueue(anyString(), eq(VERSION), eq(2), eq(4L));
    }

    @Test
    void repeatedRetryReturnsExistingSuccessor() {
        when(mapper.job(BASE, JOB)).thenReturn(new JobRow(JOB, DOC, VERSION, "FAILED", "TEST_FAILURE", 1, 3));
        when(mapper.lockById(BASE, DOC)).thenReturn(new DocumentLock(DOC, 3, null, false));
        Target successor = target("retry", 2, 3, Status.SUCCEEDED, "fingerprint");
        when(mapper.latest(DOC)).thenReturn(successor);
        when(mapper.successor(VERSION, 1)).thenReturn(successor);

        var result = service.retry(null, JOB, "request");

        assertThat(result.created()).isFalse();
        assertThat(result.job().jobId()).isEqualTo("retry");
        verify(mapper, never()).enqueue(anyString(), eq(VERSION), eq(2), eq(3L));
    }

    @Test
    void equalUploadReusesLatestTaskAndPlainOfflineUploadIsRejected() {
        var input = new UploadInput("标题", "https://docs.jiguang.cn/document", "ALL", "ALL", "内容");
        when(mapper.lockByKey(BASE, input.sourceUrl(), input.platform(), input.appliesTo()))
                .thenReturn(new DocumentLock(DOC, 1, null, false));
        assertThat(service.upload(input, false, "request").created()).isTrue();
        var fingerprint = ArgumentCaptor.forClass(String.class);
        verify(mapper).insertVersion(anyString(), eq(DOC), eq(1), eq(input.title()), eq(input.rawContent()),
                fingerprint.capture(), eq(MarkdownSplitter.PROFILE));
        when(mapper.latest(DOC)).thenReturn(target(JOB, 1, 1, Status.PENDING, fingerprint.getValue()));
        assertThat(service.upload(input, false, "repeat").job().jobId()).isEqualTo(JOB);

        when(mapper.lockByKey(BASE, input.sourceUrl(), input.platform(), input.appliesTo()))
                .thenReturn(new DocumentLock(DOC, 2, null, true));
        assertThatThrownBy(() -> service.upload(input, false, "repeat-offline")).isInstanceOf(ApiException.class);
        assertThat(service.upload(input, true, "explicit-reimport").created()).isTrue();
        verify(mapper).bumpRevision(DOC);
    }

    @Test
    void detailUsesActiveTitleAndRawWhileShowingTheFailedLatestTask() {
        when(mapper.document(BASE, DOC)).thenReturn(new Summary(DOC, "生效标题", "https://docs.jiguang.cn/document",
                "ALL", "ALL", "old-version", false, JOB, VERSION, "FAILED", "TEST_FAILURE", BASE));
        when(mapper.rawContent("old-version")).thenReturn("生效原文");

        var result = service.detail(null, DOC);

        assertThat(result.document().title()).isEqualTo("生效标题");
        assertThat(result.document().state()).isEqualTo(State.ACTIVE);
        assertThat(result.document().latestJob().status()).isEqualTo(Status.FAILED);
        assertThat(result.rawContent()).isEqualTo("生效原文");
    }

    private static Target target(String id, int attempt, long revision, Status status, String fingerprint) {
        return new Target(id, VERSION, 1, attempt, revision, status.name(), null, fingerprint, MarkdownSplitter.PROFILE);
    }
}
