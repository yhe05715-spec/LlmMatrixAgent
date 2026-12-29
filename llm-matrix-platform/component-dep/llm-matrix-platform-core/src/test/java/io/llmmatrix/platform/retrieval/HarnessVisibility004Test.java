package io.llmmatrix.platform.retrieval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.model.ModelService;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MATRIX_004_TEST_URL", matches=".+")
class HarnessVisibility004Test {
    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID owner = UUID.randomUUID();
    private final UUID session = UUID.randomUUID();
    private record Source(UUID base, UUID chunk, UUID version) {}

    @Test void singleSnapshotKeepsOnlyAuthorizedAnswers() {
        var source = new PGSimpleDataSource();
        source.setURL(System.getenv("MATRIX_004_TEST_URL"));
        source.setUser(System.getenv("PGUSER"));
        source.setPassword(System.getenv("PGPASSWORD"));
        assertThat(source.getDatabaseName()).isEqualTo("llm_matrix_test");
        source.setCurrentSchema("matrix,public");
        var db = JdbcClient.create(source);
        var tx = new JdbcTransactionManager(source);
        var search = spy(new SearchService(db,mock(ModelService.class),tx,0.42));
        var store = new HarnessStore(db,mapper,search);
        RequestContext.start("004","004",RequestContext.Caller.ENGAGELAB_MA);
        try {
            new TransactionTemplate(tx).executeWithoutResult(transaction -> {
                transaction.setRollbackOnly();
                var first = fixture(db);
                var second = fixture(db);
                db.sql("INSERT INTO harness_thread(id,owner_key,app,revision) VALUES(?,?,'engagelab-ma',50)")
                        .params(session,owner).update();
                for (int i=1;i<=50;i++) {
                    var payload = mapper.createObjectNode().put("question","fixture");
                    var refs = payload.putObject("answer").put("status","ANSWERED").put("answer","valid").putArray("citations");
                    refs.addObject().put("chunkId",first.chunk.toString()).put("versionId",first.version.toString());
                    if (i%2 == 0) refs.addObject().put("chunkId",second.chunk.toString()).put("versionId",second.version.toString());
                    db.sql("""
                        INSERT INTO harness_run(run_id,owner_key,app,turn_id,thread_id,request_hash,trace_id,state,
                                                revision,payload,deadline,finished_at)
                        VALUES(gen_random_uuid(),?,'engagelab-ma',gen_random_uuid(),?,'fixture','004','COMPLETED',
                               ?,cast(? AS jsonb),now(),now())
                        """).params(owner,session,i,payload.toString()).update();
                }
                var detail = new HarnessStore.Command("detail",owner,session,null,null,0,null,0,null,null);
                var before = ((JsonNode)store.execute(detail)).path("turns");
                assertThat(before.size()).isEqualTo(50);
                for (var turn:before) assertThat(turn.at("/answer/status").asText()).isEqualTo("ANSWERED");
                verify(search,only()).visibleVersions(Set.of(first.chunk,second.chunk));
                assertThat(db.sql("DELETE FROM application_knowledge_base WHERE base_id=?").param(second.base).update()).isOne();
                var after = ((JsonNode)store.execute(detail)).path("turns");
                assertThat(after.size()).isEqualTo(50);
                for (int i=0;i<50;i++) {
                    var answer = after.get(i).path("answer");
                    assertThat(answer.path("status").asText()).isEqualTo(i%2==0 ? "ANSWERED" : "INSUFFICIENT_EVIDENCE");
                    if (i%2!=0) assertThat(answer.path("citations").isEmpty()).isTrue();
                }
                db.sql("UPDATE knowledge_document SET active_version_id=NULL,offline_at=now() WHERE base_id=?")
                        .param(first.base).update();
                var offline = ((JsonNode)store.execute(detail)).path("turns");
                for (var turn:offline) assertThat(turn.at("/answer/status").asText()).isEqualTo("INSUFFICIENT_EVIDENCE");
            });
        } finally { RequestContext.clear(); }
    }

    private Source fixture(JdbcClient db) {
        var base = UUID.randomUUID();
        db.sql("""
            INSERT INTO knowledge_base(id,tenant_key,code,name,visibility,status,embedding_profile)
            VALUES(?,'local',?,'004 fixture','PUBLIC','ENABLED','{}')
            """).params(base,"test-"+base).update();
        db.sql("""
            INSERT INTO application_knowledge_base(tenant_key,application_id,base_id)
            SELECT tenant_key,id,? FROM ai_application WHERE tenant_key='local' AND code='engagelab-ma'
            """).param(base).update();
        var document = UUID.randomUUID();
        var version = UUID.randomUUID();
        var chunk = UUID.randomUUID();
        db.sql("INSERT INTO knowledge_document(id,base_id,canonical_url) VALUES(?,?,?)")
                .params(document,base,"https://example.invalid/"+document).update();
        db.sql("""
            INSERT INTO knowledge_document_version(id,document_id,version_no,title,raw_content,fingerprint,profile)
            VALUES(?,?,1,'fixture','fixture','004','{}')
            """).params(version,document).update();
        db.sql("""
            INSERT INTO knowledge_chunk(id,version_id,ordinal,title_path,source_span,content,embedding_text,identifiers,embedding)
            VALUES(?,?,0,'fixture','{}','fixture','fixture','{}',array_fill(1.0::real,ARRAY[1024])::vector)
            """).params(chunk,version).update();
        db.sql("UPDATE knowledge_document SET active_version_id=? WHERE id=?").params(version,document).update();
        return new Source(base,chunk,version);
    }
}
