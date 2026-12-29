package io.llmmatrix.platform.retrieval;

import com.pgvector.PGvector;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import io.llmmatrix.platform.model.ModelService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "MATRIX_INGEST_TEST_DB_URL", matches = ".+")
class MultiBaseSearchPostgresTest {
    private static final UUID JPUSH = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String DIGEST = "a".repeat(64);
    private static final String QUERY = "register_event trigger_journey";
    private JdbcClient jdbc;
    private Flyway flyway;
    private JdbcTransactionManager transactions;
    private SearchService search;
    private ModelService models;

    @BeforeEach
    void connectToDisposableDatabase() {
        var source = new PGSimpleDataSource();
        source.setURL(System.getenv("MATRIX_INGEST_TEST_DB_URL"));
        source.setUser(System.getenv("MATRIX_INGEST_TEST_DB_USER"));
        source.setPassword(System.getenv("MATRIX_INGEST_TEST_DB_PASSWORD"));
        assertThat(source.getDatabaseName()).endsWith("_test");
        String schema = "search_test_" + UUID.randomUUID().toString().replace("-", "");
        source.setCurrentSchema(schema + ",public");
        flyway = Flyway.configure().dataSource(source).defaultSchema(schema).schemas(schema).cleanDisabled(false).load();
        flyway.migrate();
        jdbc = JdbcClient.create(source);
        transactions = new JdbcTransactionManager(source);
        models = mock(ModelService.class);
        when(models.profile()).thenReturn(DIGEST);
        when(models.embed(anyList(), isNull(), eq(DIGEST))).thenReturn(List.of(vector(1, 0)));
        search = new SearchService(jdbc, models, transactions, 0.42);
        as(Caller.ENGAGELAB_MA);
    }

    @AfterEach
    void cleanDatabase() {
        RequestContext.clear();
        if (flyway != null) flyway.clean();
    }

    @Test
    void emptyAuthorizationAndInvalidSelectionNeverCallTheModel() {
        UUID unbound = base("local", "other", "PUBLIC", "ENABLED");
        assertThat(search.retrieve(QUERY, null, null, null, null).gate()).isEqualTo("INSUFFICIENT");
        assertThatThrownBy(() -> search.retrieve(QUERY, null, null, null, List.of(unbound)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
        assertThatThrownBy(() -> search.retrieve(QUERY, null, null, null, List.of()))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(400));
        assertThatThrownBy(() -> search.retrieve(QUERY, null, null, null, List.of(unbound, unbound)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(400));
        bind(unbound);
        Piece hit = piece(unbound, "disabled-app", "Disabled app cannot read this", 1, "register_event");
        jdbc.sql("UPDATE ai_application SET enabled=false WHERE code='engagelab-ma'").update();
        assertThat(search.retrieve(QUERY, null, null, 5, null).hits()).isEmpty();
        assertThat(search.valid(Map.of(hit.chunk(), hit.version()))).isFalse();
        RequestContext.clear();
        assertThatThrownBy(() -> search.search(QUERY, null, null, null, SearchService.Mode.HYBRID))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(403));
        verifyNoInteractions(models);
    }

    @Test
    void bothLanesFilterBeforeRankingAndReturnAuthorizedSourceMetadata() {
        UUID journeys = base("local", "journeys", "PUBLIC", "ENABLED");
        UUID events = base("local", "events", "PUBLIC", "ENABLED");
        UUID unbound = base("local", "unbound", "PUBLIC", "ENABLED");
        UUID hidden = base("local", "hidden", "PRIVATE", "ENABLED");
        UUID disabled = base("local", "disabled", "PUBLIC", "DISABLED");
        UUID foreign = base("other", "journeys", "PUBLIC", "ENABLED");
        for (UUID allowed : List.of(journeys, events, hidden, disabled)) bind(allowed);
        Piece journey = piece(journeys, "journey", "Journey instructions", .8, "trigger_journey");
        Piece event = piece(events, "event", "Event instructions", .7, "register_event");
        piece(unbound, "unbound", "Unbound high score", 1, "register_event,trigger_journey");
        piece(hidden, "hidden", "Private high score", 1, "register_event,trigger_journey");
        piece(disabled, "disabled", "Disabled high score", 1, "register_event,trigger_journey");
        piece(foreign, "foreign", "Foreign high score", 1, "register_event,trigger_journey");
        takeOffline(piece(journeys, "offline", "Offline high score", 1, "register_event,trigger_journey"));
        var retired = piece(events, "retired", "Retired high score", 1, "register_event,trigger_journey");
        publishReplacement(retired);

        var union = search.retrieve(QUERY, null, null, 2, List.of(journeys, events));
        assertThat(union.gate()).isEqualTo("PASS");
        assertThat(union.hits()).extracting(row -> row.hit().evidence().chunkId())
                .containsExactlyInAnyOrder(journey.chunk(), event.chunk());
        assertThat(union.hits()).extracting(row -> row.hit().evidence().baseName())
                .containsExactlyInAnyOrder("journeys", "events");
        assertThat(union.hits()).allSatisfy(row -> {
            assertThat(row.vectorRank()).isBetween(1, 2);
            assertThat(row.identifierRank()).isBetween(1, 2);
        });
        verify(models).embed(List.of(QUERY), null, DIGEST);
        assertThat(search.retrieve(QUERY, null, null, 2, List.of(journeys)).gate()).isEqualTo("INSUFFICIENT");
        assertThat(search.valid(Map.of(journey.chunk(), journey.version(), event.chunk(), event.version()))).isTrue();
        assertThat(search.valid(Map.of(retired.chunk(), retired.version()))).isFalse();

        as(Caller.JPUSH_SUPPORT);
        assertThat(search.retrieve(QUERY, null, null, 2, null).hits()).isEmpty();
        assertThat(search.valid(Map.of(journey.chunk(), journey.version()))).isFalse();
    }

    @Test
    void keepsPerBaseCandidatesAndDeduplicatesTheSameSourceAndText() {
        UUID journeys = base("local", "journeys", "PUBLIC", "ENABLED");
        UUID events = base("local", "events", "PUBLIC", "ENABLED");
        bind(journeys);
        bind(events);
        piece(journeys, "shared", "Shared instructions", .9, "register_event,trigger_journey");
        piece(events, "shared", "Shared instructions", .8, "register_event,trigger_journey");
        piece(journeys, "extra", "Extra instructions", .85, "trigger_journey");
        Piece onlyInEvents = piece(events, "event", "Registration instructions", .72, "register_event");
        var result = search.retrieve(QUERY, null, null, 3, null);
        assertThat(result.hits()).extracting(row -> row.hit().evidence().content())
                .containsExactlyInAnyOrder("Shared instructions", "Extra instructions", "Registration instructions");
        assertThat(result.hits().stream().filter(row -> row.hit().evidence().chunkId().equals(onlyInEvents.chunk())))
                .singleElement().satisfies(row -> assertThat(row.vectorRank()).isEqualTo(4));
    }

    @Test
    void rechecksScopeAfterModelIoAndEvidenceInASeparateSnapshot() {
        UUID journeys = base("local", "journeys", "PUBLIC", "ENABLED");
        bind(journeys);
        Piece hit = piece(journeys, "journey", "Current instructions", 1, "trigger_journey");
        var pairs = Map.of(hit.chunk(), hit.version());
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var mutation = new TransactionTemplate(transactions);
        mutation.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outer.executeWithoutResult(status -> {
            assertThat(jdbc.sql("SELECT count(*) FROM application_knowledge_base").query(Long.class).single()).isEqualTo(2);
            assertThat(search.valid(pairs)).isTrue();
            mutation.executeWithoutResult(change -> unbind(journeys));
            assertThat(jdbc.sql("SELECT count(*) FROM application_knowledge_base").query(Long.class).single()).isEqualTo(2);
            assertThat(search.valid(pairs)).isFalse();
        });
        bind(journeys);
        when(models.embed(anyList(), isNull(), eq(DIGEST))).thenAnswer(call -> {
            unbind(journeys);
            return List.of(vector(1, 0));
        });
        assertThat(search.retrieve("trigger_journey", null, null, null, null).hits()).isEmpty();
        bind(journeys);
        takeOffline(hit);
        assertThat(search.valid(pairs)).isFalse();
    }

    @Test
    void administrationCanInspectEnabledLibrariesIndependentlyOfApplicationBindings() {
        UUID events = base("local", "events", "PUBLIC", "ENABLED");
        UUID disabled = base("local", "disabled", "PUBLIC", "DISABLED");
        Piece event = piece(events, "event", "Event instructions", 1, "register_event");
        Piece original = piece(JPUSH, "jpush", "Push instructions", 1, "register_event");

        as(Caller.LOCAL_ADMIN);
        assertThat(search.diagnose("register_event", 5, SearchService.Mode.IDENTIFIER, List.of(events)).hits())
                .extracting(row -> row.hit().evidence().chunkId()).containsExactly(event.chunk());
        assertThat(search.diagnose("register_event", 5, SearchService.Mode.IDENTIFIER, null).hits())
                .extracting(row -> row.hit().evidence().chunkId()).containsExactly(original.chunk());
        assertThatThrownBy(() -> search.diagnose("register_event", 5, SearchService.Mode.IDENTIFIER, List.of(disabled)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(409));
        assertThatThrownBy(() -> search.diagnose("register_event", 5, SearchService.Mode.IDENTIFIER, List.of(UUID.randomUUID())))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(404));
        verifyNoInteractions(models);
    }

    @Test
    void maNaturalLanguageUsesSemanticGateAndRequiresExplicitTechnicalIdentifiers() {
        UUID events = base("local", "events", "PUBLIC", "ENABLED");
        bind(events);
        piece(events, "events", "How to record a signup event", 1, "register_event");
        for (String query : List.of("如何配置用户注册事件？", "How can I track registration and tag users?")) {
            assertThat(search.retrieve(query, null, null, 5, null).gate()).isEqualTo("PASS");
        }
        assertThat(search.retrieve("How do I configure missing_event?", null, null, 5, null).gate())
                .isEqualTo("INSUFFICIENT");
    }

    private UUID base(String tenant, String code, String visibility, String status) {
        return jdbc.sql("""
                INSERT INTO knowledge_base(id,tenant_key,code,name,visibility,status,embedding_profile)
                VALUES(gen_random_uuid(),:tenant,:code,:code,:visibility,:status,jsonb_build_object('digest',CAST(:digest AS text)))
                RETURNING id
                """).param("tenant", tenant).param("code", code).param("visibility", visibility)
                .param("status", status).param("digest", DIGEST).query(UUID.class).single();
    }

    private void bind(UUID base) {
        jdbc.sql("""
                INSERT INTO application_knowledge_base(tenant_key,application_id,base_id)
                SELECT tenant_key,id,:base FROM ai_application WHERE tenant_key='local' AND code='engagelab-ma'
                """).param("base", base).update();
    }

    private void unbind(UUID base) {
        jdbc.sql("DELETE FROM application_knowledge_base WHERE base_id=:base").param("base", base).update();
    }

    private Piece piece(UUID base, String source, String content, double cosine, String terms) {
        String url = "https://example.invalid/" + source;
        double x = cosine;
        String vector = new PGvector(vector((float) x, (float) Math.sqrt(1 - x * x))).toString();
        UUID document = jdbc.sql("""
                INSERT INTO knowledge_document(id,base_id,canonical_url) VALUES(gen_random_uuid(),:base,:url) RETURNING id
                """).param("base", base).param("url", url).query(UUID.class).single();
        UUID version = jdbc.sql("""
                INSERT INTO knowledge_document_version(id,document_id,version_no,title,raw_content,fingerprint,profile)
                VALUES(gen_random_uuid(),:document,1,'Test document',:content,'test','{}')
                RETURNING id
                """).param("document", document).param("content", content).query(UUID.class).single();
        UUID chunk = jdbc.sql("""
                INSERT INTO knowledge_chunk(id,version_id,ordinal,title_path,source_span,content,embedding_text,identifiers,embedding)
                VALUES(gen_random_uuid(),:version,0,'Section','{}',:content,:content,string_to_array(:terms,','),CAST(:vec AS vector))
                RETURNING id
                """).param("version", version).param("content", content).param("terms", terms).param("vec", vector)
                .query(UUID.class).single();
        jdbc.sql("UPDATE knowledge_document SET active_version_id=:version WHERE id=:id")
                .param("version", version).param("id", document).update();
        return new Piece(document, version, chunk);
    }

    private void takeOffline(Piece hit) {
        jdbc.sql("UPDATE knowledge_document SET active_version_id=NULL, offline_at=now() WHERE id=:id")
                .param("id", hit.document()).update();
    }

    private void publishReplacement(Piece hit) {
        UUID replacement = jdbc.sql("""
                INSERT INTO knowledge_document_version (id, document_id, version_no, title, raw_content, fingerprint, profile)
                VALUES (gen_random_uuid(), :document, 2, 'New title', 'New content', 'replacement', '{}')
                RETURNING id
                """).param("document", hit.document()).query(UUID.class).single();
        jdbc.sql("UPDATE knowledge_document SET active_version_id=:version WHERE id=:id")
                .param("version", replacement).param("id", hit.document()).update();
    }

    private static float[] vector(float x, float y) {
        float[] result = new float[ModelService.DIMENSIONS];
        result[0] = x;
        result[1] = y;
        return result;
    }

    private static void as(Caller caller) {
        RequestContext.start("search-request", "search-trace", caller);
    }

    private record Piece(UUID document, UUID version, UUID chunk) {}
}
