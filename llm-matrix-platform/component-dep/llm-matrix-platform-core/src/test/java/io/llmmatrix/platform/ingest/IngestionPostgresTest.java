package io.llmmatrix.platform.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.llmmatrix.platform.model.ModelService;
import io.llmmatrix.platform.retrieval.SearchService;
import static org.mockito.Mockito.*;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.catalog.CatalogService;
import io.llmmatrix.platform.catalog.CatalogService.BaseStatus;
import io.llmmatrix.platform.catalog.CatalogService.EditBase;
import io.llmmatrix.platform.catalog.CatalogService.NewBase;
import io.llmmatrix.platform.ingest.AdminDocuments.Accepted;
import io.llmmatrix.platform.ingest.AdminDocuments.Job;
import io.llmmatrix.platform.ingest.AdminDocuments.Status;
import io.llmmatrix.platform.ingest.IngestionMapper.Work;
import io.llmmatrix.platform.ingest.UploadValidator.UploadInput;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "MATRIX_INGEST_TEST_DB_URL", matches = ".+")
class IngestionPostgresTest {
    private JdbcClient jdbc;
    private Flyway flyway;
    private IngestionMapper mapper;
    private TransactionTemplate transactions;
    private IngestionService service;

    @BeforeEach
    void connectToOptInTestDatabase() throws Exception {
        String schema = "ingest_test_" + UUID.randomUUID().toString().replace("-", "");
        var dataSource = new PGSimpleDataSource();
        dataSource.setURL(System.getenv("MATRIX_INGEST_TEST_DB_URL"));
        dataSource.setUser(System.getenv("MATRIX_INGEST_TEST_DB_USER"));
        dataSource.setPassword(System.getenv("MATRIX_INGEST_TEST_DB_PASSWORD"));
        assertThat(dataSource.getDatabaseName()).endsWith("_test");
        dataSource.setCurrentSchema(schema + ",public");
        flyway = Flyway.configure().dataSource(dataSource).defaultSchema(schema).schemas(schema)
                .cleanDisabled(false).load();
        flyway.migrate();

        jdbc = JdbcClient.create(dataSource);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(IngestionMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(IngestionMapper.class);
        transactions = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        service = new IngestionService(mapper, new ChunkStore(jdbc));
    }

    @AfterEach
    void cleanIsolatedSchema() {
        RequestContext.clear();
        if (flyway != null) {
            flyway.clean();
        }
    }

    @Test
    void concurrentSameTargetCreatesOneVersionAndOneJob() throws Exception {
        UploadInput input = input("# 并发\n\n正文。");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> { start.await(); return upload(input); });
            var second = executor.submit(() -> { start.await(); return upload(input); });
            start.countDown();
            Accepted a = first.get(15, TimeUnit.SECONDS);
            Accepted b = second.get(15, TimeUnit.SECONDS);
            assertThat(a.job().jobId()).isEqualTo(b.job().jobId());
            assertThat(a.created()).isNotEqualTo(b.created());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document_version").query(Long.class).single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_ingestion_job").query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void chunkInsertRollsBackWhenActivePointerUpdateFails() {
        Job initial = upload(input("# 初版\n\n旧事实。")).job();
        Work first = readyToPublish(initial);
        publish(initial, first);
        assertThat(service.job(null, initial.jobId()).status()).isEqualTo(Status.SUCCEEDED);

        Job update = upload(input("# 更新\n\n新事实。")).job();
        Work second = readyToPublish(update);
        jdbc.sql("""
                CREATE FUNCTION reject_test_publication() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'intentional publication failure';
                END
                $$
                """).update();
        jdbc.sql("""
                CREATE TRIGGER reject_publication BEFORE UPDATE OF active_version_id ON knowledge_document
                FOR EACH ROW EXECUTE FUNCTION reject_test_publication()
                """).update();

        assertThatThrownBy(() -> publish(update, second)).isInstanceOf(DataAccessException.class);

        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_chunk WHERE version_id = :id")
                .param("id", UUID.fromString(update.versionId())).query(Long.class).single()).isZero();
        assertThat(service.detail(null, initial.documentId()).document().activeVersionId()).isEqualTo(initial.versionId());
        assertThat(service.detail(null, initial.documentId()).rawContent()).contains("旧事实");
        assertThat(service.job(null, update.jobId()).status()).isEqualTo(Status.PUBLISHING);
    }

    @Test
    void bothRankersExcludeStaleOfflineAndOtherTenantsBeforeLimit() {
        for (int i = 0; i < 13; i++) {
            var input = new UploadInput("测试文档", "https://example.invalid/" + i, "ALL", "ALL",
                    "# 章节\n\n字段 msg_id。");
            Job job = upload(input).job();
            publish(job, readyToPublish(job));
        }
        jdbc.sql("INSERT INTO knowledge_base SELECT gen_random_uuid(),'other',code,visibility,embedding_profile,now(),name FROM knowledge_base").update();
        jdbc.sql("UPDATE knowledge_document SET base_id=(SELECT id FROM knowledge_base WHERE tenant_key='other') WHERE canonical_url NOT IN ('https://example.invalid/12','https://example.invalid/11','https://example.invalid/10')").update();
        jdbc.sql("UPDATE knowledge_document SET active_version_id=null,offline_at=now() WHERE canonical_url='https://example.invalid/11'").update();
        jdbc.sql("UPDATE knowledge_document SET active_version_id=null WHERE canonical_url='https://example.invalid/10'").update();
        var model = mock(ModelService.class);
        float[] vector = new float[1024];
        vector[0] = 1;
        when(model.profile()).thenReturn("test-digest");
        when(model.embed(List.of("msg_id"), null, "test-digest")).thenReturn(List.of(vector));
        var search = new SearchService(jdbc, model, transactions.getTransactionManager(), 0.42);
        RequestContext.start("search-test", "search-test", RequestContext.Caller.JPUSH_SUPPORT);
        for (var mode : SearchService.Mode.values()) {
            var result = search.search("msg_id", null, null, 5, mode);
            assertThat(result.hits()).extracting(r -> r.hit().evidence().sourceUrl())
                    .containsExactly("https://example.invalid/12");
            assertThat(result.gate()).isEqualTo("PASS");
        }
        jdbc.sql("UPDATE knowledge_base SET status='DISABLED'").update();
        assertThatThrownBy(() -> upload(input("blocked"))).isInstanceOf(io.llmmatrix.platform.api.ApiException.class);
        assertThat(search.search("msg_id", null, null, 5, SearchService.Mode.HYBRID).hits()).isEmpty();
        jdbc.sql("UPDATE knowledge_base SET status='ENABLED'").update();
        jdbc.sql("DELETE FROM application_knowledge_base").update();
        for (var mode : SearchService.Mode.values()) {
            assertThat(search.search("msg_id", null, null, 5, mode).hits()).isEmpty();
        }
    }

    @Test
    void restartRecoversInterruptedEmbeddingAndRejectsLatePublishAfterOffline() {
        Job original = upload(input("# 文档\n\n正文。")).job();
        assertThat(service.claim()).isEqualTo(original.jobId());
        assertThat(mapper.transition(original.jobId(), "PARSING", "EMBEDDING", null)).isOne();
        assertThat(mapper.recoverInterrupted()).isOne();
        assertThat(mapper.recoverInterrupted()).isZero();
        var retry = transactions.execute(s -> service.retry(null, original.jobId(), "retry-req")).job();
        Work work = readyToPublish(retry);
        publish(retry, work);
        assertThat(service.job(null, retry.jobId()).status()).isEqualTo(Status.SUCCEEDED);
        Job update = upload(input("# 文档\n\n新版。")).job();
        Work late = readyToPublish(update);
        transactions.execute(s -> service.offline(null, original.documentId(), "offline-req"));
        publish(update, late);
        assertThat(service.detail(null, original.documentId()).document().activeVersionId()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_chunk").query(Long.class).single()).isOne();
    }

    @Test
    void disableDuringEmbeddingBlocksPublication() {
        Job job = upload(input("# Test\n\nBody")).job();
        Work work = readyToPublish(job);
        jdbc.sql("UPDATE knowledge_base SET status='DISABLED'").update();
        assertThatThrownBy(() -> publish(job,work)).isInstanceOf(MarkdownSplitter.SplitFailure.class);
        assertThat(jdbc.sql("SELECT count(*) FROM knowledge_document WHERE active_version_id IS NOT NULL")
                .query(Long.class).single()).isZero();
    }

    @Test
    void sameSourceAndWorkerProfilesAreIndependentAcrossBases() {
        var catalog = new CatalogService(jdbc);
        var first = transactions.execute(s -> catalog.createBase(new NewBase("ma-journey", "旅程", ""), "create"));
        var second = transactions.execute(s -> catalog.createBase(new NewBase("ma-events", "事件", ""), "create"));
        String firstBase = first.id().toString();
        String secondBase = second.id().toString();
        UploadInput input = input("# 同名来源\n\n同一份内容。");
        Job firstJob = upload(firstBase, input).job();
        publish(firstJob, readyToPublish(firstJob), "first-digest");
        Job secondJob = upload(secondBase, input).job();
        Work secondWork = readyToPublish(secondJob);
        assertThat(secondWork.baseId()).isEqualTo(secondBase);
        assertThat(secondWork.baseDigest()).isNull();
        publish(secondJob, secondWork, "second-digest");

        assertThat(firstJob.documentId()).isNotEqualTo(secondJob.documentId());
        assertThat(upload(firstBase, input).job()).isEqualTo(service.job(firstBase, firstJob.jobId()));
        assertThat(service.documents(firstBase, 1, 20).total()).isOne();
        assertThat(service.documents(secondBase, 1, 20).items()).singleElement().satisfies(document -> {
            assertThat(document.documentId()).isEqualTo(secondJob.documentId());
            assertThat(document.baseId()).isEqualTo(secondBase);
        });
        assertThat(service.documents(null, 1, 20).items()).isEmpty();
        assertThat(service.chunks(secondBase, secondJob.documentId(), 1, 20).items()).singleElement()
                .satisfies(chunk -> assertThat(chunk.baseId()).isEqualTo(secondBase));
        assertThat(service.detail(secondBase, secondJob.documentId()).rawContent()).isEqualTo(input.rawContent());
        assertThatThrownBy(() -> service.detail(firstBase, secondJob.documentId()))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        assertThatThrownBy(() -> service.chunks(firstBase, secondJob.documentId(), 1, 20))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        assertThatThrownBy(() -> service.job(null, secondJob.jobId()))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        assertThatThrownBy(() -> transactions.execute(s -> service.retry(firstBase, secondJob.jobId(), "wrong-base")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        assertThatThrownBy(() -> transactions.execute(s -> service.offline(firstBase, secondJob.documentId(), "wrong-base")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        assertThat(service.detail(secondBase, secondJob.documentId()).document().activeVersionId())
                .isEqualTo(secondJob.versionId());
    }

    @Test
    void disableAndRestoreRequireManualRetryEvenWhenAnOldPublisherIsStillRunning() {
        var catalog = new CatalogService(jdbc);
        var base = transactions.execute(s -> catalog.createBase(new NewBase("ma-events", "事件", ""), "create"));
        String baseId = base.id().toString();
        Job original = upload(baseId, input("# 文档\n\n旧事实。")).job();
        publish(original, readyToPublish(original));
        Job update = upload(baseId, input("# 文档\n\n新事实。")).job();
        Work late = readyToPublish(update);
        Job unrelated = upload(input("# 其他库\n\n应继续入库。")).job();
        var otherSource = new UploadInput("排队文档", "https://example.invalid/other", "ALL", "ALL", "排队正文。");
        Job pending = upload(baseId, otherSource).job();

        transactions.execute(s -> catalog.editBase(base.id(),
                new EditBase("事件", "", BaseStatus.DISABLED, 1L), "disable"));
        assertThat(service.job(baseId, update.jobId()).errorCode()).isEqualTo("BASE_DISABLED");
        assertThat(service.job(baseId, pending.jobId()).status()).isEqualTo(Status.FAILED);
        assertThat(service.job(null, unrelated.jobId()).status()).isEqualTo(Status.PENDING);
        assertThatThrownBy(() -> transactions.execute(s -> service.retry(baseId, update.jobId(), "retry-disabled")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(409));
        assertThatThrownBy(() -> upload(baseId, input("停用后拒绝写入")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(409));
        assertThatThrownBy(() -> transactions.execute(s -> service.offline(baseId, original.documentId(), "offline-disabled")))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(409));
        assertThat(service.detail(baseId, original.documentId()).rawContent()).contains("旧事实");
        publish(unrelated, readyToPublish(unrelated));
        transactions.execute(s -> catalog.editBase(base.id(),
                new EditBase("事件", "", BaseStatus.ENABLED, 2L), "restore"));
        publish(update, late);
        assertThat(service.job(baseId, update.jobId()).status()).isEqualTo(Status.FAILED);
        assertThat(service.detail(baseId, original.documentId()).rawContent()).contains("旧事实");
        assertThat(service.claim()).isNull();

        Job retry = transactions.execute(s -> service.retry(baseId, update.jobId(), "manual-retry")).job();
        publish(retry, readyToPublish(retry));
        assertThat(retry.versionId()).isEqualTo(update.versionId());
        assertThat(service.detail(baseId, original.documentId()).rawContent()).contains("新事实");
    }

    private Accepted upload(UploadInput input) {
        return transactions.execute(status -> service.upload(input, false, "upload-req"));
    }

    private Accepted upload(String baseId, UploadInput input) {
        return transactions.execute(status -> service.upload(baseId, input, false, "upload-req"));
    }

    private Work readyToPublish(Job job) {
        String claimed = transactions.execute(status -> service.claim());
        assertThat(claimed).isEqualTo(job.jobId());
        Work work = mapper.work(job.jobId());
        assertThat(work).isNotNull();
        assertThat(mapper.transition(job.jobId(), "PARSING", "EMBEDDING", null)).isEqualTo(1);
        assertThat(mapper.transition(job.jobId(), "EMBEDDING", "PUBLISHING", null)).isEqualTo(1);
        return work;
    }

    private void publish(Job job, Work work) {
        publish(job, work, "test-digest");
    }

    private void publish(Job job, Work work, String digest) {
        var pieces = new MarkdownSplitter().split(work.title(), work.rawContent());
        float[] vector = new float[1024];
        vector[0] = 1;
        List<float[]> vectors = pieces.stream().map(piece -> vector).toList();
        transactions.executeWithoutResult(status -> service.publish(job.jobId(), work, pieces, vectors, digest));
    }

    private static UploadInput input(String raw) {
        return new UploadInput("测试文档", "https://example.invalid/isolated", "ALL", "ALL", raw);
    }
}
