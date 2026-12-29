const tableGroups = {
  '应用与权限': {
    ai_application: '应用身份和启用状态。检索入口会按租户与应用解析调用权限。',
    application_knowledge_base: '应用到知识库的多对多授权。连接使用租户和实体 ID 的组合键。',
  },
  '知识与入库': {
    knowledge_base: '知识库范围、状态和向量化配置。禁用或归档影响检索范围。',
    knowledge_document: '一篇逻辑文档。active_version_id 指向当前检索可见版本。',
    knowledge_document_version: '每次更新的原文与处理配置。新版本可先入队，再切换生效指针。',
    knowledge_chunk: '版本下的标题路径、正文、标识符和向量。ordinal 给出版本内顺序。',
    knowledge_ingestion_job: '某个版本的一次处理尝试。expected_revision 约束发布时的文档版本。',
  },
  'MA 会话与运行': {
    harness_thread: '会话标识、归属、revision 和最新结构化记忆。memory 表示当前状态。',
    harness_run: '每次执行的状态、关联号、轮次编号和结果。清理后可能只保留执行凭据。',
  },
  '日志与迁移': {
    model_call_log: '按 trace_id 查问答模型调用，按 job_id 查入库向量化。Token 用量可以为空。',
    operation_audit_log: '知识库、文档或应用管理操作。入库接受与版本发布可分别追溯。',
    flyway_schema_history: 'Flyway 维护的迁移历史，记录版本、脚本、校验值与执行结果。',
  },
};

const measuredCalls = [
  ['修复前 · 查询向量化', 'qwen3-embedding:0.6b', '62 ms'],
  ['修复后 · 查询向量化', 'qwen3-embedding:0.6b', '99 ms'],
  ['修复后 · 回答生成', 'deepseek-flash', '2,864 ms'],
];

const scenarios = {
  query: {
    title: '一次 MA 问答',
    intro: '第一轮问「如何创建一个自动化旅程？」，第二轮问「第二步怎么做」。逐步查看同一轮请求读写了什么。',
    comparison: ['修复后', '修复前'],
    exercise: '先预测修复前 model_call_log 会有几行，再切到修复前第 4 步核对。能向别人解释为什么 Embedding 成功却没有生成调用，就掌握了这次排障。',
    reference: '../specs/008-ma-journey-follow-up/acceptance.md',
    steps: [
      {
        name: '接收请求与锁定执行',
        action: '页面提交当前问题和执行身份。服务端校验会话归属与版本，在 harness_run 登记 RUNNING。进度使用 SSE 事件返回。',
        data: { question: '第二步怎么做', sessionId: '会话 S', turnId: '轮次 B', version: 1, state: 'RUNNING' },
        tables: ['harness_thread', 'harness_run'],
        code: ['SupportChatController.java', 'HarnessStore.java'],
      },
      {
        name: '恢复会话记忆',
        action: 'Harness 读取已提交的 memory，选用流程标识与来源轮次。上一轮回答文本供回看，新回答使用本次复核通过的文档证据。',
        before: '原实现没有把「第二步怎么做」识别成可继承创建流程的追问。这次请求可用于检索的上下文为空。',
        data: { selectedMemory: { topic: '自动化旅程', procedure: '创建用户旅程', source: '轮次 A' } },
        beforeData: { selectedMemory: {} },
        tables: ['harness_thread'],
        code: ['HarnessContext.java', 'MaJourneySteps.java'],
      },
      {
        name: '向量化和混合检索',
        action: '中台解析应用授权与生效版本，向量和标识符两路召回再融合。查询向量产生一次模型调用记录。',
        before: '检索词只有「第二步怎么做」，召回的 5 条是小节标题，覆盖创建、管理与发布的不同阶段。',
        data: { query: '创建用户旅程 步骤二 向工作流程中添加组件', provider: 'Ollama', model_call: 'QUERY_EMBEDDING' },
        beforeData: { query: '第二步怎么做', candidate_count: 5, result_type: '小节标题' },
        tables: ['ai_application', 'application_knowledge_base', 'knowledge_document', 'knowledge_chunk', 'model_call_log'],
        code: ['MaJourneySteps.java', 'SearchService.java'],
      },
      {
        name: '复核证据与生成',
        action: '只纳入创建阶段步骤二的正文，并复核授权及生效版本。DeepSeek 使用本次证据生成，服务端核对引用。',
        before: '过滤标题后缺少可用正文，服务返回 INSUFFICIENT_EVIDENCE。数据库记录查询向量化成功，这次没有 PUBLIC_CHAT。',
        data: { section: '1. 创建用户旅程 > 步骤二：向工作流程中添加组件', cited_passages: 2, model_call: 'PUBLIC_CHAT' },
        beforeData: { eligible_passages: 0, status: 'INSUFFICIENT_EVIDENCE' },
        tables: ['knowledge_chunk', 'knowledge_document_version', 'model_call_log'],
        code: ['SupportChatService.java', 'EvidencePolicy.java'],
      },
      {
        name: '提交结果与返回 done',
        action: '在同一事务更新会话版本、记忆和本轮结果。提交成功后，SSE 返回 done。断开时可以按 turnId 查询后续状态。',
        before: '依据不足也是已完成的业务结果。该轮可保存拒答结果，流程记忆沿用提交前状态。',
        data: { run_state: 'COMPLETED', result_status: 'ANSWERED', revision: 2, citations: 2 },
        beforeData: { run_state: 'COMPLETED', result_status: 'INSUFFICIENT_EVIDENCE' },
        tables: ['harness_thread', 'harness_run'],
        code: ['SupportChatController.java', 'HarnessGateway.java', 'HarnessStore.java'],
      },
    ],
  },
  ingestion: {
    title: '一次文档入库',
    intro: '观察从新版本入队到原子发布。编号、临时状态与向量片段用于演示，页面下方提供实际任务快照。',
    comparison: ['发布成功', '更新失败'],
    exercise: '切换到「更新失败」，解释为什么旧版本仍能被客服检索到。然后上传自己的测试 Markdown，保存任务编号，导出一份真实快照。',
    steps: [
      {
        name: '注册文档与版本',
        action: '入口验证库状态、格式和来源等条件。服务写入或复用逻辑文档，创建新版本和入库任务。相同指纹在符合条件时可复用已有任务。',
        data: { document: 'D1', version: 'V2', old_active: 'V1', status: 'PENDING' },
        tables: ['knowledge_document', 'knowledge_document_version', 'knowledge_ingestion_job', 'operation_audit_log'],
        code: ['IngestionService.java'],
      },
      {
        name: '领取任务与解析 Markdown',
        action: 'Worker 领取任务并标记 PARSING。切分器保留标题路径和来源位置信息，同时构造用于向量化的文本。',
        data: { status: 'PARSING', title_path: '创建旅程 > 1. 创建用户旅程', ordinal: 0 },
        tables: ['knowledge_ingestion_job', 'knowledge_document_version'],
        code: ['IngestionWorker.java', 'MarkdownSplitter.java'],
      },
      {
        name: '批量向量化',
        action: 'Worker 将切片的 embeddingText 按批发送给 Embedding 模型，校验数量、维度与数值，并关联 job_id 记录调用。',
        before: '此处演示向量化失败。任务记录失败原因，新版本尚未发布。',
        data: { status: 'EMBEDDING', dimension: 1024, '向量前三项（示意）': [0.025, -0.113, 0.032] },
        beforeData: { status: 'FAILED', error_code: 'EMBEDDING_UNAVAILABLE', active_version_id: 'V1' },
        tables: ['knowledge_ingestion_job', 'model_call_log'],
        code: ['IngestionWorker.java', 'ModelService.java'],
      },
      {
        name: '原子发布',
        action: '发布事务检查文档 revision 和任务是否仍是当前目标，然后一起写入切片、切换 active_version_id、把任务更新为 SUCCEEDED。',
        before: '向量化失败时跳过发布。旧版本 V1 的生效指针未变，仍可检索。',
        data: { 'knowledge_chunk.version_id': 'V2', active_version_id: 'V2', status: 'SUCCEEDED' },
        beforeData: { active_version_id: 'V1', status: 'FAILED' },
        tables: ['knowledge_chunk', 'knowledge_document', 'knowledge_ingestion_job', 'operation_audit_log'],
        code: ['IngestionService.java', 'ChunkStore.java'],
      },
    ],
  },
};
