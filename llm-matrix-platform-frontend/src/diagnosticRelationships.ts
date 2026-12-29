import type { DiagnosticTable } from './api/admin'

export interface DiagnosticRelation {
  id: string
  source: string
  target: string
  sourceColumns: string[]
  targetColumns: string[]
  kind: 'foreign' | 'logical'
  detail?: string
}

export interface RecordFilter {
  field: string
  value: string
}

export const tableGroups = [
  { name: '工具与附件', tables: ['mcp_server','agent_tool','application_tool','harness_tool_execution','harness_attachment'] },
  { name: '应用与凭证', tables: ['ai_application', 'application_credential', 'application_knowledge_base'] },
  { name: '知识与入库', tables: ['knowledge_base', 'knowledge_document', 'knowledge_document_version',
    'knowledge_chunk', 'knowledge_ingestion_job', 'knowledge_ingestion_stage'] },
  { name: '会话与执行', tables: ['harness_thread', 'harness_run'] },
  { name: '日志与审计', tables: ['operation_audit_log', 'model_call_log'] },
  { name: '数据库迁移', tables: ['flyway_schema_history'] },
] as const

export const tableTitles: Readonly<Record<string, string>> = {
  mcp_server:'MCP 服务',agent_tool:'工具目录',application_tool:'工具授权',harness_tool_execution:'工具执行',harness_attachment:'会话附件',
  ai_application: '应用', application_credential: '应用凭证', application_knowledge_base: '应用授权的知识库',
  knowledge_base: '知识库', knowledge_document: '逻辑文档', knowledge_document_version: '文档版本',
  knowledge_chunk: '知识切片', knowledge_ingestion_job: '入库任务', knowledge_ingestion_stage: '入库状态事件',
  harness_thread: '会话', harness_run: '轮次执行',
  operation_audit_log: '操作审计', model_call_log: '模型调用', flyway_schema_history: '数据库迁移历史',
}

const traceRelation: DiagnosticRelation = {
  id: 'trace_link',
  source: 'harness_run',
  target: 'model_call_log',
  sourceColumns: ['trace_id'],
  targetColumns: ['trace_id'],
  kind: 'logical',
  detail: '同一个关联号可以找到本轮的查询向量化和生成调用。',
}

export function diagnosticRelations(tables: DiagnosticTable[]): DiagnosticRelation[] {
  const byName = new Map(tables.map(table => [table.name, table]))
  const relations = tables.flatMap(table => table.keys.flatMap(key => {
    if (key.kind !== 'f' || !key.target || !byName.has(key.target)) return []
    return [{
      id: table.name + '.' + (key.name ?? key.definition),
      source: table.name,
      target: key.target,
      sourceColumns: key.sourceColumns ?? [],
      targetColumns: key.targetColumns ?? [],
      kind: 'foreign' as const,
    }]
  }))
  if ([traceRelation.source, traceRelation.target].every(table =>
    byName.get(table)?.columns.some(col => col.name === 'trace_id'))) {
    return [...relations, traceRelation]
  }
  return relations
}

const filterableFields = new Set(['id', 'application_id', 'base_id', 'document_id', 'version_id',
  'active_version_id', 'thread_id', 'job_id', 'run_id', 'turn_id', 'tenant_key', 'trace_id','server_code','code','name','tool_name'])

export function relatedRecordFilters(relation: DiagnosticRelation, row: Record<string, unknown>): RecordFilter[] {
  const { sourceColumns, targetColumns } = relation
  if (sourceColumns.length !== targetColumns.length || targetColumns.length === 0) return []
  const matches: RecordFilter[] = []
  for (const [index, field] of targetColumns.entries()) {
    const value = row[sourceColumns[index]]
    if (!filterableFields.has(field) || typeof value !== 'string' || !value) return []
    matches.push({ field, value })
  }
  return matches
}
