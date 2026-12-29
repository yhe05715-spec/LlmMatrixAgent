/** Display labels for the database inspector. Field identifiers and query projections stay unchanged. */
const commonLabels: Readonly<Record<string, string>> = {
  runtime:'执行引擎', termination:'终止原因', round_no:'模型轮次', diagnostic:'脱敏调用摘要', run_id:'运行 ID',
  tenant_key: '租户标识',
  application_id: '应用 ID',
  base_id: '知识库 ID',
  document_id: '文档 ID',
  version_id: '文档版本 ID',
  job_id: '入库任务 ID',
  app: '应用编码',
  owner_key: '访客归属标识',
  trace_id: '链路关联号',
  request_id: '请求编号',
  created_at: '创建时间',
  updated_at: '更新时间',
  recorded_at: '记录时间',
  started_at: '开始时间',
  finished_at: '结束时间',
  error_code: '错误码',
  revision: '修订号',
  description: '说明',
}

const tableLabels: Readonly<Record<string, Readonly<Record<string, string>>>> = {
  mcp_server: { code:'服务编码', endpoint:'服务地址', enabled:'是否启用' },
  agent_tool: { name:'工具名称', server_code:'服务编码',remote_name:'原始工具名',input_schema:'参数定义',enabled:'是否启用' },
  application_tool: {tool_name:'工具名称'},
  harness_tool_execution: {id:'执行记录 ID',run_id:'运行 ID',tool_name:'工具名称',call_id:'工具调用 ID',status:'执行状态',latency_ms:'耗时（毫秒）'},
  harness_attachment: {id:'附件 ID',thread_id:'会话 ID',mime:'媒体类型',data:'图片二进制内容',file_bytes:'图片字节数'},
  ai_application: {
    id: '应用 ID', code: '应用编码', name: '应用名称', enabled: '是否启用',
    revision: '应用配置修订号', name_length: '应用名称字符数',
  },
  application_credential: {
    id: '凭证 ID', label: '凭证名称', created_at: '签发时间', revoked_at: '撤销时间',
    secret_digest: '凭证校验摘要',
  },
  application_knowledge_base: {
    created_at: '授权绑定时间',
  },
  flyway_schema_history: {
    installed_rank: '迁移执行序号', version: '迁移版本', description: '迁移说明',
    type: '迁移类型', script: '迁移脚本名', checksum: '脚本校验值', installed_by: '执行迁移的数据库用户',
    installed_on: '迁移执行时间', execution_time: '执行耗时（毫秒）', success: '是否成功',
  },
  harness_run: {
    run_id: '执行记录 ID', turn_id: '对话轮次 ID', thread_id: '会话 ID',
    request_hash: '请求幂等校验摘要', state: '本轮执行状态', revision: '本轮提交后的会话版本',
    payload: '已保存的问答和执行记录', deadline: '执行截止时间', payload_retained: '是否保留本轮记录',
  },
  harness_thread: {
    id: '会话 ID', revision: '当前会话版本', memory: '当前结构化会话记忆',
    has_slots: '是否存在记忆字段',
  },
  knowledge_base: {
    id: '知识库 ID', code: '知识库编码', name: '知识库名称', visibility: '可见范围',
    embedding_profile: '向量化配置', status: '知识库状态', revision: '知识库配置修订号',
    name_length: '知识库名称字符数', embedding_profile_configured: '是否已初始化向量配置',
  },
  knowledge_chunk: {
    id: '切片 ID', ordinal: '文档版本内的切片序号', title_path: '文档标题路径',
    source_span: '原文中的切片位置', content: '切片正文', embedding_text: '用于向量化的文本',
    identifiers: '检索标识符列表', embedding: '切片向量', heading_depth: '标题路径层数',
    content_length: '切片正文字符数', identifier_count: '检索标识符数量', embedding_dimensions: '向量维度',
  },
  knowledge_document: {
    id: '逻辑文档 ID', canonical_url: '规范化来源地址', platform: '适用平台', applies_to: '适用版本范围',
    revision: '文档修订号', active_version_id: '当前生效的文档版本 ID', offline_at: '下架时间',
    has_source_url: '是否有来源地址',
  },
  knowledge_document_version: {
    id: '文档版本 ID', version_no: '文档内的版本序号', title: '文档标题', raw_content: 'Markdown 原文',
    fingerprint: '文档内容指纹', profile: '文档处理配置',
    title_length: '文档标题字符数', raw_content_length: '文档原文字符数',
  },
  knowledge_ingestion_job: {
    id: '入库任务 ID', attempt: '该版本的处理尝试序号', expected_revision: '发布时要求的文档修订号',
    status: '入库任务当前状态',
  },
  knowledge_ingestion_stage: {
    id: '状态事件 ID', status: '该事件记录的任务状态',
  },
  model_call_log: {
    id: '模型调用记录 ID', purpose: '调用用途', model: '模型名称', status: '调用结果状态',
    latency_ms: '调用耗时（毫秒）', input_tokens: '输入 Token 数', output_tokens: '输出 Token 数',
  },
  operation_audit_log: {
    id: '操作审计记录 ID', action: '操作类型', entrypoint: '操作入口', result: '操作结果',
    details: '操作附加信息',
  },
}

export function diagnosticFieldLabel(table: string, field: string): string {
  return (Object.hasOwn(tableLabels, table) && Object.hasOwn(tableLabels[table], field) ? tableLabels[table][field] : undefined)
    ?? (Object.hasOwn(commonLabels, field) ? commonLabels[field] : '待补充中文说明')
}
