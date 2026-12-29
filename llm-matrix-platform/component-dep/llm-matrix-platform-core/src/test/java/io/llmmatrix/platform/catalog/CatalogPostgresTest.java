package io.llmmatrix.platform.catalog;

import static org.assertj.core.api.Assertions.*;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.catalog.CatalogService.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named="MATRIX_INGEST_TEST_DB_URL", matches=".+")
class CatalogPostgresTest {
    private final String schema = "catalog_" + UUID.randomUUID().toString().replace("-", "");
    private Flyway flyway;
    private JdbcClient db;
    private CatalogService catalog;
    private TransactionTemplate tx;

    @BeforeEach
    void setup() {
        var ds = new PGSimpleDataSource();
        ds.setURL(System.getenv("MATRIX_INGEST_TEST_DB_URL"));
        ds.setUser(System.getenv("MATRIX_INGEST_TEST_DB_USER"));
        ds.setPassword(System.getenv("MATRIX_INGEST_TEST_DB_PASSWORD"));
        assertThat(ds.getDatabaseName()).endsWith("_test");
        ds.setCurrentSchema(schema + ",public");
        var config = Flyway.configure().dataSource(ds).defaultSchema(schema).schemas(schema).cleanDisabled(false);
        config.target("2").load().migrate();
        flyway = config.target("latest").load();
        db = JdbcClient.create(ds);
        tx = new TransactionTemplate(new JdbcTransactionManager(ds));
        catalog = new CatalogService(db);
    }

    @AfterEach
    void cleanup() {
        if (flyway != null) flyway.clean();
    }

    @Test
    void upgradeRetainsActiveDocumentAndVector() {
        db.sql("INSERT INTO knowledge_document(id,base_id,canonical_url) SELECT gen_random_uuid(),id,'https://example.org/doc' FROM knowledge_base").update();
        db.sql("INSERT INTO knowledge_document_version(id,document_id,version_no,title,raw_content,fingerprint,profile) SELECT gen_random_uuid(),id,1,'doc','body','hash','{}' FROM knowledge_document").update();
        db.sql("UPDATE knowledge_document SET active_version_id=(SELECT id FROM knowledge_document_version)").update();
        db.sql("INSERT INTO knowledge_chunk(id,version_id,ordinal,title_path,source_span,content,embedding_text,embedding) SELECT gen_random_uuid(),id,0,'doc','{}','body','body',array_fill(1::real,ARRAY[1024])::vector FROM knowledge_document_version").update();
        String snapshot = "SELECT base_id,d.id,active_version_id,c.id AS chunk,embedding::text FROM knowledge_document d JOIN knowledge_chunk c ON c.version_id=d.active_version_id";
        var before = db.sql(snapshot).query().singleRow();
        flyway.migrate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(db.sql(snapshot).query().singleRow()).isEqualTo(before);
        assertThat(catalog.listBases().getFirst().documentCount()).isEqualTo(1);
        var apps = catalog.listApplications();
        assertThat(apps).hasSize(2);
        for (var app : apps) {
            if (app.code().equals("jpush-support")) assertThat(app.effectiveBaseIds()).containsExactly((UUID)before.get("base_id"));
            else assertThat(app.baseIds()).isEmpty();
        }
    }

    @Test
    void disableRetainsBindingButArchiveRequiresDetach() {
        flyway.migrate();
        var base = tx.execute(t -> catalog.createBase(new NewBase("ma-data","事件",""),"create"));
        var id = base.id();
        var appId = ma().id();
        tx.executeWithoutResult(t -> catalog.replaceBindings(appId,new Bindings(1L,List.of(id)),"bind"));
        tx.executeWithoutResult(t -> catalog.editBase(id,new EditBase("事件","",BaseStatus.DISABLED,1L),"disable"));
        assertThat(ma().baseIds()).containsExactly(id);
        assertThat(ma().effectiveBaseIds()).isEmpty();
        var archive = new EditBase("事件","",BaseStatus.ARCHIVED,2L);
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> catalog.editBase(id,archive,"blocked")))
                .isInstanceOfSatisfying(ApiException.class,e -> assertThat(e.status()).isEqualTo(409));
        tx.executeWithoutResult(t -> catalog.replaceBindings(appId,new Bindings(2L,List.of()),"detach"));
        tx.executeWithoutResult(t -> catalog.editBase(id,archive,"archive"));
        tx.executeWithoutResult(t -> catalog.editBase(id,new EditBase("事件","",BaseStatus.DISABLED,3L),"restore"));
        assertThat(db.sql("SELECT count(*) FROM operation_audit_log WHERE result='SUCCESS'").query(Long.class).single()).isEqualTo(6);
    }

    private Application ma() {
        return catalog.listApplications().stream().filter(a -> a.code().equals("engagelab-ma")).findFirst().orElseThrow();
    }

    @Test
    void concurrentSavesCannotOverwriteEachOther() throws Exception {
        flyway.migrate();
        var appId = ma().id();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = new ArrayList<Future<Integer>>();
            for (String code : List.of("ma-data","ma-journey")) {
                var base = tx.execute(t -> catalog.createBase(new NewBase(code,code,""),code));
                attempts.add(pool.submit(() -> {
                    start.await(5,TimeUnit.SECONDS);
                    try {
                        tx.executeWithoutResult(t -> catalog.replaceBindings(appId,new Bindings(1L,List.of(base.id())),code));
                        return 200;
                    } catch (ApiException e) { return e.status(); }
                }));
            }
            assertThat(List.of(attempts.getFirst().get(10,TimeUnit.SECONDS),attempts.getLast().get(10,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(200,409);
            assertThat(ma().baseIds()).hasSize(1);
        }
    }
}
