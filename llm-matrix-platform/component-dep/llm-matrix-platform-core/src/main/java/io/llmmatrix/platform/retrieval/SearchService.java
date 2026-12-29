package io.llmmatrix.platform.retrieval;

import com.pgvector.PGvector;
import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import io.llmmatrix.platform.ingest.Identifiers;
import io.llmmatrix.platform.model.ModelService;
import io.llmmatrix.platform.model.Safety;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SearchService {
    private static final Logger LOG = LoggerFactory.getLogger(SearchService.class);
    private static final String PUBLIC_BASE = "WHERE b.tenant_key='local' AND b.visibility='PUBLIC'";
    private static final String APP_SCOPE = """
            FROM knowledge_base b
            JOIN application_knowledge_base ab ON ab.base_id=b.id AND ab.tenant_key=b.tenant_key
            JOIN ai_application app ON app.id=ab.application_id AND app.tenant_key=ab.tenant_key
            """ + PUBLIC_BASE + " AND app.code=:app AND app.enabled";
    private static final String APP_BASES = "SELECT b.id, b.status='ENABLED' AS enabled " + APP_SCOPE;
    private static final String ADMIN_BASES = """
            SELECT b.id, b.status='ENABLED' AS enabled FROM knowledge_base b
            """ + PUBLIC_BASE;
    private static final String DOCUMENTS = """
            FROM knowledge_chunk c
            JOIN knowledge_document_version v ON c.version_id=v.id
            JOIN knowledge_document d ON v.document_id=d.id AND d.active_version_id=v.id
            JOIN knowledge_base b ON b.id=d.base_id
            WHERE d.offline_at IS NULL
            """;
    private static final String PUBLISHED = DOCUMENTS + " AND b.id IN (:baseIds) ";
    private static final String VISIBLE_REFERENCES = "SELECT c.id,c.version_id " + DOCUMENTS
            + " AND c.id IN (:ids) AND b.id IN (SELECT b.id " + APP_SCOPE + " AND b.status='ENABLED')";
    private static final String SEARCH_SCOPE = PUBLISHED + """
              AND (:platform='' OR d.platform='ALL' OR lower(d.platform)=lower(:platform))
              AND (:version='' OR d.applies_to='ALL' OR d.applies_to=:version)
            """;
    private static final String SELECT = """
            SELECT c.id, v.id AS version_id, v.title, c.title_path, d.canonical_url, c.content,
                   c.identifiers, b.id AS base_id, b.name AS base_name,
            """;
    private static final String VECTOR_CANDIDATES = """
            WITH candidates AS (
            """ + SELECT + """
                  c.embedding <=> CAST(:vec AS vector) AS distance
            """ + SEARCH_SCOPE + """
            ), ranked AS (
                SELECT *, row_number() OVER (PARTITION BY base_id ORDER BY distance, id) AS base_rank
                FROM candidates
            )
            SELECT * FROM ranked WHERE base_rank <= :topK ORDER BY distance, id
            """;
    private static final String IDENTIFIER_CANDIDATES = """
            WITH candidates AS (
            """ + SELECT + """
                  NULL::float8 AS distance,
                  (SELECT count(*) FROM unnest(c.identifiers) id
                   WHERE id = ANY(string_to_array(:terms, ','))) AS matches
            """ + SEARCH_SCOPE + """
                  AND c.identifiers && string_to_array(:terms, ',')
            ), ranked AS (
                SELECT *, row_number() OVER (PARTITION BY base_id ORDER BY matches DESC, id) AS base_rank
                FROM candidates
            )
            SELECT * FROM ranked WHERE base_rank <= :topK ORDER BY matches DESC, id
            """;
    private final JdbcClient jdbc;
    private final TransactionTemplate snapshot;
    private final ModelService models;
    private final double minSimilarity;

    public SearchService(JdbcClient jdbc, ModelService models, PlatformTransactionManager tx,
                         @Value("${MATRIX_MIN_SIMILARITY:0.42}") double minSimilarity) {
        this.jdbc = jdbc;
        this.models = models;
        this.minSimilarity = minSimilarity;
        snapshot = new TransactionTemplate(tx);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public enum Mode { VECTOR, IDENTIFIER, HYBRID }
    public record Evidence(UUID chunkId, UUID versionId, String title, String section,
                           String sourceUrl, String content, UUID baseId, String baseName) {}
    public record Hit(Evidence evidence, List<String> matched, Double distance) {}
    public record Ranked(Hit hit, Integer vectorRank, Integer identifierRank, double score) {}
    public record Result(List<Ranked> hits, String gate, String reason, long latencyMs, Map<String,Long> stageMs) {}

    private record BaseScope(UUID id, boolean enabled) {}
    private record SourceText(String url, String content) {}

    // Compatibility for trusted in-process callers of the original single-application search.
    public Result search(String query, String platform, String version, Integer topK, Mode mode) {
        Caller caller = RequestContext.caller();
        requireApplication(caller);
        return search(query, platform, version, topK, mode, null, caller);
    }

    public Result retrieve(String query, String platform, String version, Integer topK, List<UUID> baseIds) {
        Caller caller = RequestContext.caller();
        requireApplication(caller);
        return search(query, platform, version, topK, Mode.HYBRID, baseIds, caller);
    }

    public Result diagnose(String query, Integer topK, Mode mode, List<UUID> baseIds) {
        if (RequestContext.caller() != Caller.LOCAL_ADMIN) throw forbidden();
        return search(query, null, null, topK, mode, baseIds, Caller.LOCAL_ADMIN);
    }

    private Result search(String query, String platform, String version, Integer topK, Mode mode,
                          List<UUID> requested, Caller caller) {
        if (query == null || query.isBlank() || query.length() > 2000 || mode == null
                || topK != null && (topK < 1 || topK > 10)) {
            throw new ApiException(400, "INVALID_REQUEST", "请检查检索问题与返回数量");
        }
        if (requested != null && (requested.isEmpty() || requested.stream().anyMatch(Objects::isNull)
                || new HashSet<>(requested).size() != requested.size())) {
            throw new ApiException(400, "INVALID_REQUEST", "请选择至少一个知识库且不得重复");
        }
        if (Safety.restricted(query)) throw new ApiException(403, "FORBIDDEN", "请移除敏感内容");

        long start = System.nanoTime();
        List<String> terms = caller == Caller.ENGAGELAB_MA ? Identifiers.extractTechnical(query) : Identifiers.extract(query);
        Map<String,Long> times = new LinkedHashMap<>();
        Map<String,Object> args = new HashMap<>();
        args.put("platform", Objects.toString(platform, "").trim());
        args.put("version", Objects.toString(version, "").trim());
        int limit = topK == null ? 5 : topK;
        args.put("topK", limit);
        String profile = null;
        if (mode != Mode.IDENTIFIER) {
            boolean hasScope = Boolean.TRUE.equals(snapshot.execute(status -> !scope(caller, requested).isEmpty()));
            if (!hasScope) return result(List.of(), terms, mode, start, times);
            long embeddingStarted = System.nanoTime();
            profile = models.profile();
            float[] vector = models.embed(List.of(query), null, profile).getFirst();
            args.put("vec", new PGvector(vector).toString());
            times.put("embedding", elapsed(embeddingStarted));
        }

        // Authorization and both ranks share a fresh snapshot after provider I/O.
        String digest = profile;
        return snapshot.execute(status -> {
            var allowed = scope(caller, requested);
            if (allowed.isEmpty()) return result(List.of(), terms, mode, start, times);
            args.put("baseIds", allowed);
            return rank(args, terms, mode, digest, limit, start, times);
        });
    }

    private List<UUID> scope(Caller caller, List<UUID> requested) {
        List<BaseScope> bases;
        if (caller == Caller.LOCAL_ADMIN) {
            var query = requested == null
                    ? jdbc.sql(ADMIN_BASES + " AND b.code='jpush-public'")
                    : jdbc.sql(ADMIN_BASES + " AND b.id IN (:ids)").param("ids", requested);
            bases = query.query(SearchService::readBase).list();
            if (bases.size() != (requested == null ? 1 : requested.size())) {
                throw new ApiException(404, "NOT_FOUND", "知识库不存在");
            }
            if (requested != null && bases.stream().anyMatch(base -> !base.enabled())) {
                throw new ApiException(409, "CONFLICT", "请选择已启用的知识库");
            }
        } else {
            var query = jdbc.sql(APP_BASES + (requested == null ? "" : " AND b.id IN (:ids)"))
                    .param("app", RequestContext.applicationCode());
            if (requested != null) query.param("ids", requested);
            bases = query.query(SearchService::readBase).list();
            if (requested != null && bases.size() != requested.size()) throw forbidden();
        }
        return bases.stream().filter(BaseScope::enabled).map(BaseScope::id).toList();
    }

    private static BaseScope readBase(ResultSet row, int rowNumber) throws SQLException {
        return new BaseScope(row.getObject("id", UUID.class), row.getBoolean("enabled"));
    }

    private Result rank(Map<String,Object> args, List<String> terms, Mode mode, String digest,
                        int limit, long start, Map<String,Long> times) {
        List<Hit> semantic = List.of(), exact = List.of();
        if (mode != Mode.IDENTIFIER) {
            long t = System.nanoTime();
            args.put("digest", digest);
            boolean incompatible = jdbc.sql("SELECT EXISTS(SELECT 1 " + SEARCH_SCOPE
                    + " AND (b.embedding_profile->>'digest') IS DISTINCT FROM :digest)")
                    .params(args).query(Boolean.class).single();
            if (incompatible) throw new ApiException(503, "MODEL_CHANGED", "向量模型已改变，请重新构建索引");
            semantic = candidates(VECTOR_CANDIDATES, args, terms);
            times.put("vector", elapsed(t));
        }
        if (mode != Mode.VECTOR && !terms.isEmpty()) {
            long t = System.nanoTime();
            args.put("terms", String.join(",", terms));
            exact = candidates(IDENTIFIER_CANDIDATES, args, terms);
            times.put("identifier", elapsed(t));
        }
        long t = System.nanoTime();
        var ranked = fuse(semantic, exact, limit);
        times.put("fusion", elapsed(t));
        return result(ranked, terms, mode, start, times);
    }

    private Result result(List<Ranked> ranked, List<String> terms, Mode mode, long start, Map<String,Long> times) {
        boolean covered = ranked.stream().flatMap(h -> h.hit().matched().stream())
                .collect(Collectors.toSet()).containsAll(terms);
        boolean related = ranked.stream().anyMatch(h -> h.hit().distance() != null
                && 1 - h.hit().distance() >= minSimilarity);
        String reason = ranked.isEmpty() ? "未召回有效资料" : !covered ? "缺少指定标识符的依据" :
                terms.isEmpty() && !related ? "语义相关度不足" : "符合检索条件";
        String gate = !ranked.isEmpty() && covered && (!terms.isEmpty() || related) ? "PASS" : "INSUFFICIENT";
        long latency = elapsed(start);
        LOG.info("trace={} app={} mode={} gate={} hits={} elapsedMs={}", RequestContext.traceId(),
                RequestContext.applicationCode(), mode, gate,
                ranked.stream().map(r -> r.hit().evidence().chunkId()).toList(), latency);
        return new Result(ranked, gate, reason, latency, times);
    }

    private List<Hit> candidates(String sql, Map<String,Object> params, List<String> terms) {
        return jdbc.sql(sql).params(params).query((rs, row) -> {
            var evidence = new Evidence(rs.getObject("id", UUID.class), rs.getObject("version_id", UUID.class),
                    rs.getString("title"), rs.getString("title_path"), rs.getString("canonical_url"),
                    rs.getString("content"), rs.getObject("base_id", UUID.class), rs.getString("base_name"));
            var ids = Arrays.asList((String[]) rs.getArray("identifiers").getArray());
            return new Hit(evidence, terms.stream().filter(ids::contains).toList(), rs.getObject("distance", Double.class));
        }).list();
    }

    static List<Ranked> fuse(List<Hit> vectors, List<Hit> exact, int limit) {
        var byId = new HashMap<UUID,Ranked>();
        for (int i = 0; i < vectors.size(); i++) {
            Hit row = vectors.get(i);
            byId.put(row.evidence().chunkId(), new Ranked(row, i + 1, null, 1.0 / (61 + i)));
        }
        for (int i = 0; i < exact.size(); i++) {
            Hit row = exact.get(i);
            UUID id = row.evidence().chunkId();
            Ranked prev = byId.getOrDefault(id, new Ranked(row, null, null, 0));
            byId.put(id, new Ranked(prev.hit(), prev.vectorRank(), i + 1, prev.score() + 1.0 / (61 + i)));
        }
        var ordered = byId.values().stream().sorted(Comparator.comparingDouble(Ranked::score).reversed()
                .thenComparing(hit -> hit.hit().evidence().chunkId())).toList();
        Set<SourceText> seen = new HashSet<>();
        return ordered.stream().filter(row -> {
            Evidence evidence = row.hit().evidence();
            return seen.add(new SourceText(evidence.sourceUrl(), evidence.content()));
        }).limit(limit).toList();
    }

    public boolean valid(Map<UUID,UUID> pairs) {
        Caller caller = RequestContext.caller();
        requireApplication(caller);
        if (pairs.isEmpty()) return false;
        return Boolean.TRUE.equals(snapshot.execute(status -> pairs.equals(visibleVersions(pairs.keySet()))));
    }

    // One statement uses one PostgreSQL snapshot for bindings, published versions and all requested chunks.
    Map<UUID,UUID> visibleVersions(Set<UUID> ids) {
        Caller caller = RequestContext.caller();
        requireApplication(caller);
        if (ids.isEmpty()) return Map.of();
        return jdbc.sql(VISIBLE_REFERENCES).param("ids",ids).param("app",RequestContext.applicationCode())
                .query((r,n) -> Map.entry(r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
                .list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static void requireApplication(Caller caller) {
        if (!caller.publicApplication()) throw forbidden();
    }

    private static ApiException forbidden() {
        return new ApiException(403, "FORBIDDEN", "应用无权访问此检索范围");
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
