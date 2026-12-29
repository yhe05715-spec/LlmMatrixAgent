package io.llmmatrix.platform.diagnostics;

import static java.util.stream.Collectors.joining;

import io.llmmatrix.platform.api.ApiException;
import java.util.Arrays;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Explicit per-table projections keep sensitive and newly introduced columns out of the browser. */
final class TableDataReader {
    record Column(String name, String expression, String note) {
        String select() {
            return expression + " AS " + name;
        }
    }

    record DisplayColumn(String name, String note) {}
    record Page(int page, int size, boolean hasNext, List<DisplayColumn> columns, List<Map<String, Object>> rows) {}
    private record Table(String order, List<Column> columns) {}

    private static final Map<String, Table> TABLES = Map.ofEntries(
        Map.entry("mcp_server", table("code","code enabled")),
        Map.entry("agent_tool", table("name","name server_code remote_name enabled")),
        Map.entry("application_tool", table("application_id,tool_name","application_id tool_name")),
        Map.entry("harness_tool_execution", table("created_at DESC,id","id run_id round_no tool_name call_id status latency_ms created_at")),
        Map.entry("harness_attachment", table("created_at DESC,id","id thread_id mime created_at",
            summary("file_bytes","octet_length(data)","图片字节数"))),
        Map.entry("ai_application", table("updated_at DESC, id DESC",
            "id tenant_key code enabled revision updated_at",
            summary("name_length", "char_length(name)", "应用显示名称的字符数"))),
        Map.entry("application_credential", table("created_at DESC, id DESC",
            "id application_id label created_at revoked_at")),
        Map.entry("application_knowledge_base", table("created_at DESC, tenant_key, application_id, base_id",
            "tenant_key application_id base_id created_at")),
        Map.entry("knowledge_base", table("updated_at DESC, id DESC",
            "id tenant_key code visibility status revision created_at updated_at",
            summary("embedding_profile_configured", "embedding_profile <> '{}'::jsonb", "向量配置是否已初始化"),
            summary("name_length", "char_length(name)", "知识库显示名称的字符数"))),
        Map.entry("knowledge_document", table("created_at DESC, id DESC",
            "id base_id platform applies_to revision active_version_id offline_at created_at",
            summary("has_source_url", "canonical_url <> ''", "来源地址是否存在，完整地址仅在文档管理展示"))),
        Map.entry("knowledge_document_version", table("created_at DESC, id DESC",
            "id document_id version_no created_at",
            summary("title_length", "char_length(title)", "文档标题字符数"),
            summary("raw_content_length", "char_length(raw_content)", "Markdown 原文字符数"))),
        Map.entry("knowledge_chunk", table("created_at DESC, id DESC",
            "id version_id ordinal created_at",
            summary("heading_depth", "array_length(string_to_array(title_path, ' > '), 1)", "标题路径层数"),
            summary("content_length", "char_length(content)", "切片正文字符数"),
            summary("identifier_count", "cardinality(identifiers)", "可参与标识符检索的词项数"),
            summary("embedding_dimensions", "vector_dims(embedding)", "向量维度"))),
        Map.entry("knowledge_ingestion_job", table("updated_at DESC, id DESC",
            "id version_id attempt expected_revision status error_code created_at updated_at")),
        Map.entry("knowledge_ingestion_stage", table("id DESC", "id job_id status error_code recorded_at")),
        Map.entry("harness_thread", table("updated_at DESC, id DESC",
            "id app revision updated_at",
            summary("has_slots", "coalesce(memory->'slots' <> '{}'::jsonb, false)", "会话是否有结构化记忆，内容可在会话记忆页查看"))),
        Map.entry("harness_run", table("started_at DESC, run_id DESC",
            "run_id turn_id thread_id trace_id app runtime termination state revision started_at deadline finished_at",
            summary("payload_retained", "payload IS NOT NULL", "该轮问答记录是否仍保留"))),
        Map.entry("model_call_log", table("created_at DESC, id DESC",
            "id trace_id request_id job_id run_id round_no app purpose status latency_ms input_tokens output_tokens created_at",
            summary("model", "split_part(model, '@', 1)", "模型名称"))),
        Map.entry("operation_audit_log", table("created_at DESC, id DESC",
            "id document_id version_id base_id application_id request_id action entrypoint result created_at")),
        Map.entry("flyway_schema_history", table("installed_rank DESC",
            "installed_rank version description type script checksum installed_on execution_time success"))
    );

    private static final Set<String> UUID_FILTERS = Set.of("id", "application_id", "base_id", "document_id",
            "version_id", "active_version_id", "thread_id", "job_id", "run_id", "turn_id");
    private static final Set<String> TEXT_FILTERS = Set.of("tenant_key", "trace_id","server_code","code","name","tool_name");

    private TableDataReader() {}

    static boolean supported(String name) {
        return TABLES.containsKey(name);
    }

    static Page read(JdbcClient jdbc, String name, int page, int size, String[] match) {
        var table = TABLES.get(name);
        if (table == null) throw new ApiException(404, "TABLE_PREVIEW_UNAVAILABLE", "该表暂无行数据预览。");
        if (page < 1 || size < 1 || size > 50) {
            throw new ApiException(400, "INVALID_PREVIEW_PAGE", "页码从 1 开始，每页允许 1 至 50 条。");
        }

        // Only predefined identifiers and expressions can enter the statement. Pagination is always bound.
        String projection = table.columns().stream().map(Column::select).collect(joining(", "));
        var filters = exactFilters(table, match);
        String where = filters.isEmpty() ? "" : " WHERE " + filters.keySet().stream()
                .map(field -> field + "=:" + field).collect(joining(" AND "));
        String sql = "SELECT " + projection + " FROM matrix." + name + where + " ORDER BY " + table.order()
                + " LIMIT :limit OFFSET :offset";
        var rows = jdbc.sql(sql).params(filters).param("limit", size + 1).param("offset", (long) (page - 1) * size)
                .query().listOfRows();
        var columns = table.columns().stream().map(column -> new DisplayColumn(column.name(), column.note())).toList();
        boolean hasNext = rows.size() > size;
        return new Page(page, size, hasNext, columns, hasNext ? rows.subList(0, size) : rows);
    }

    private static Map<String, Object> exactFilters(Table table, String[] match) {
        Map<String, Object> filters = new LinkedHashMap<>();
        if (match == null) return filters;
        if (match.length == 0 || match.length > 3) throw badMatch();
        for (String item : match) {
            int separator = item.indexOf(':');
            if (separator < 1 || item.length() > 110) throw badMatch();
            String field = item.substring(0, separator);
            String value = item.substring(separator + 1);
            if (filters.containsKey(field) || table.columns().stream().noneMatch(
                    c -> c.name().equals(field) && c.expression().equals(field))) throw badMatch();
            if (UUID_FILTERS.contains(field)) {
                try {
                    UUID id = UUID.fromString(value);
                    if (!id.toString().equalsIgnoreCase(value)) throw badMatch();
                    filters.put(field, id);
                } catch (IllegalArgumentException error) {
                    throw badMatch();
                }
            } else if (TEXT_FILTERS.contains(field) && value.matches("[a-zA-Z0-9_-]{1,80}")) {
                filters.put(field, value);
            } else {
                throw badMatch();
            }
        }
        return filters;
    }

    private static ApiException badMatch() {
        return new ApiException(400, "INVALID_PREVIEW_MATCH", "关联筛选条件无效");
    }

    private static Table table(String order, String names, Column... summaries) {
        var columns = new java.util.ArrayList<Column>();
        for (String name : names.split(" ")) columns.add(new Column(name, name, ""));
        columns.addAll(Arrays.asList(summaries));
        return new Table(order, List.copyOf(columns));
    }

    private static Column summary(String name, String expression, String note) {
        return new Column(name, expression, note);
    }
}
