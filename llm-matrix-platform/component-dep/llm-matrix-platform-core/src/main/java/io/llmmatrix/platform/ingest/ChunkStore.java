package io.llmmatrix.platform.ingest;

import com.pgvector.PGvector;
import io.llmmatrix.platform.ingest.AdminDocuments.Chunk;
import io.llmmatrix.platform.ingest.AdminDocuments.Page;
import io.llmmatrix.platform.ingest.MarkdownSplitter.Piece;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ChunkStore {
    private static final int INSERT_BATCH_SIZE = 128;
    private final JdbcClient jdbc;

    public ChunkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(String versionId, List<Piece> chunks, List<float[]> vectors) {
        for (int start = 0; start < chunks.size(); start += INSERT_BATCH_SIZE) {
            int end = Math.min(start + INSERT_BATCH_SIZE, chunks.size());
            insertBatch(versionId, chunks, vectors, start, end);
        }
    }

    private void insertBatch(String versionId, List<Piece> chunks, List<float[]> vectors, int start, int end) {
        String sql = """
                INSERT INTO knowledge_chunk
                    (id, version_id, ordinal, title_path, source_span, content, embedding_text, identifiers, embedding)
                VALUES
                """;
        List<String> values = new ArrayList<>(end - start);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("version", UUID.fromString(versionId));
        for (int ordinal = start; ordinal < end; ordinal++) {
            int i = ordinal - start;
            Piece chunk = chunks.get(ordinal);
            values.add("""
                    (:id%1$d, :version, :ordinal%1$d, :path%1$d,
                    jsonb_build_object('startLine', CAST(:start%1$d AS integer), 'endLine', CAST(:end%1$d AS integer)),
                    :content%1$d, :embeddingText%1$d, string_to_array(:identifiers%1$d, ' '), :embedding%1$d)
                    """.formatted(i));
            params.put("id" + i, UUID.randomUUID());
            params.put("ordinal" + i, ordinal);
            params.put("path" + i, chunk.section());
            params.put("start" + i, chunk.startLine());
            params.put("end" + i, chunk.endLine());
            params.put("content" + i, chunk.content());
            params.put("embeddingText" + i, chunk.embeddingText());
            params.put("identifiers" + i, String.join(" ", chunk.identifiers()));
        }
        JdbcClient.StatementSpec statement = jdbc.sql(sql + String.join(", ", values)).params(params);
        for (int index = start; index < end; index++) {
            statement.param("embedding" + (index - start), new PGvector(vectors.get(index)), Types.OTHER);
        }
        if (statement.update() != end - start) {
            throw new IllegalStateException("Unexpected chunk insert count");
        }
    }

    Page<Chunk> page(String baseId, String versionId, String title, String sourceUrl, int size, long offset) {
        UUID version = UUID.fromString(versionId);
        long total = jdbc.sql("SELECT count(*) FROM knowledge_chunk WHERE version_id = :version")
                .param("version", version).query(Long.class).single();
        List<Chunk> items = jdbc.sql("""
                SELECT id, ordinal, title_path, content, embedding_text
                  FROM knowledge_chunk
                 WHERE version_id = :version
                 ORDER BY ordinal LIMIT :size OFFSET :offset
                """)
                .param("version", version).param("size", size).param("offset", offset)
                .query((rs, row) -> new Chunk(rs.getString("id"), versionId, title, rs.getString("title_path"),
                        sourceUrl, rs.getString("content"), rs.getInt("ordinal"), rs.getString("embedding_text"), baseId))
                .list();
        return new Page<>(items, total);
    }
}
