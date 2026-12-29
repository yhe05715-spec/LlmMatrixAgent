# “MA 是什么？”从发送问题到收到拒答

[002 技术方案](plan.md) · [数据字典](../../architecture/data-model.md) · [客服契约](../../../contracts/openapi/agent.yaml) · [中台契约](../../../contracts/openapi/platform.yaml)

> **这次请求正常完成，但没答出产品定义。** 本地 Ollama 成功把问题转成向量，中台找回 5 个片段，没有一个达到相关性门槛。客服用 Java 返回固定提示，未调用 DeepSeek。优化这道题，先看检索词和命中章节。

记录于 2026-12-28 02:32:34，本地 test / cloud 模式。下文使用新会话复现原问法，追踪号 `ee5d8248-73a9-43d5-9f92-a6e799a684ae` 属于复现请求。历史日志未保存问题原文，无法确认访客最初那次请求的追踪号。分数、耗时和库规模均为当时快照。

## 1　先看四层，谁调用谁

```mermaid
flowchart TB
    U["① 访客页面 · Vue 5174<br/>发送 MA是什么？ · 接收 SSE"]
    A["② MA 客服 · Spring Boot 8081<br/>会话与问题处理 → 发起检索 → 决定如何回答"]
    P["③ AI 中台 · Spring Boot 8080<br/>校验应用 → 确定可用库 → 向量化 → 排序与判定"]
    E["④ 本地 Ollama<br/>问题文本 → 1024 维向量"]
    D["④ PostgreSQL + pgvector<br/>应用授权 · 已发布片段 · 模型调用记录"]
    U -->|"POST /api/support/chat/stream"| A
    A -->|"POST /api/v1/retrievals"| P
    P -->|"问题向量化"| E
    P -->|"查权限、比向量、写用量"| D
    classDef app fill:#eaf3ff,stroke:#3974b8,color:#123962
    classDef infra fill:#e7f7ef,stroke:#298260,color:#154833
    class U,A,P app
    class E,D infra
```

箭头表示调用方向。**浏览器只向客服发起一次 POST**，进度和回答沿同一连接返回。客服通过 HTTP 调中台，数据库和模型都由中台访问。管理台只负责提前准备知识，本次在线问答没有调用管理台。

## 2　沿着这一次请求读代码

页面提交的业务字段如下。复现请求直接发到开发服务器，表中第 1 步说明在页面操作时的等价入口。

```json
{"agent":"ma","question":"MA是什么？"}
```

| 步骤 | 源码入口，点击跳转 | 这次发生了什么 |
|---|---|---|
| 1　发送 | [ChatPanel.vue L151](../../../llm-matrix-agent-frontend/src/views/chat/ChatPanel.vue#L151) `send` → [chat.ts L171](../../../llm-matrix-agent-frontend/src/api/chat.ts#L171) `askStream` | 前端选择 MA，发起 POST，以流的方式读取事件。 |
| 2　接入 | [SupportChatController L72](../../../llm-matrix-agent/component-dep/llm-matrix-agent-portal/src/main/java/io/llmmatrix/agent/portal/SupportChatController.java#L72) `stream → handle` → [streamTurn](../../../llm-matrix-agent/component-dep/llm-matrix-agent-portal/src/main/java/io/llmmatrix/agent/portal/SupportChatController.java#L146) | 检查请求、限流和会话，建立 SSE 响应，发送接收进度。 |
| 3　准备检索词 | [SupportChatService L48](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/SupportChatService.java#L48) `answer` → [MaQuestionContext L24](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/session/MaQuestionContext.java#L24) → [MaRetrievalPlan L48](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/MaRetrievalPlan.java#L48) `queries` | 独立提问，无上轮需要补全。只产生一个查询，保留原文和全角问号，`topK=5`。 |
| 4　跨服务 | [HttpKnowledgeClient L20](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/client/HttpKnowledgeClient.java#L20) `retrieve` → [Boundary L73](../../../llm-matrix-platform/llm-matrix-platform-server/src/main/java/io/llmmatrix/platform/Boundary.java#L73) → [RetrievalApi L20](../../../llm-matrix-platform/component-dep/llm-matrix-platform-sdkapi/src/main/java/io/llmmatrix/platform/retrieval/RetrievalApi.java#L20) | 携带 MA 应用凭据，用 `X-Trace-Id` 串联请求。中台从身份推导可访问库，访客不能任意指定知识库。 |
| 5　查库与向量化 | [SearchService L110](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/retrieval/SearchService.java#L110) `retrieve → search → scope` → [ModelService L163](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/model/ModelService.java#L163) `embed` | 确认范围，调用一次 `qwen3-embedding:0.6b`。模型调用在数据库事务外执行，排序前重新核对范围。 |
| 6　排序与判定 | [SearchService L189](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/retrieval/SearchService.java#L189) `rank → fuse → result` | 在可见且生效的片段内检索，返回 5 个候选及 `gate=INSUFFICIENT`。 |
| 7　提前返回 | [SupportChatService L94](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/SupportChatService.java#L94) `answerFromEvidence` → [SupportChatService L211](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/SupportChatService.java#L211) `insufficient → noEvidence` | 中台判定转为客服状态 `INSUFFICIENT_EVIDENCE`，返回固定文案，无引用。 |
| 8　页面收尾 | [SupportChatController L193](../../../llm-matrix-agent/component-dep/llm-matrix-agent-portal/src/main/java/io/llmmatrix/agent/portal/SupportChatController.java#L193) → [ChatPanel.vue L180](../../../llm-matrix-agent-frontend/src/views/chat/ChatPanel.vue#L180) | 页面逐段追加正文，收到 `done` 后确认最终结果。 |

### SSE 时间线

| 客服累计耗时 | 事件或阶段 | 页面能观察到的事实 |
|---|---|---|
| 0 ms | `progress` · accepted → plan → retrieve | 收到提问，按一个独立问题开始检索 |
| 510 ms | `progress` · rank | 返回 5 个候选，依据不足 |
| 512 ms | `progress` · decline | 客服选择拒答 |
| 随后 | `delta` → `progress` · complete → `done` | 正文分块、处理完成、返回最终答案对象 |

> 目前可用的 MA 公开文档没有足够依据回答这个问题。可以补充你要核对的功能或具体操作。

中台内部检索耗时 **210 ms**，其中问题向量化 **55 ms**。这两个耗时已包含在上层等待时间里，不能相加。仅凭这组时间也无法将差额归因于网络。这里的 `delta` 来自 Java 对已确定文本的分块，看到逐字显示不能证明大模型正在生成。

## 3　数据从哪里来，查了什么，写了什么

**提前入库**　管理端导入网页或文件 → 解析正文和章节 → 按结构切片 → 对每个片段做 Embedding → 保存向量和来源 → 发布文档版本。切片由解析和分块代码完成，Embedding 负责把文本转换成可比较的向量。在线提问只需计算问题向量。

**在线读取**　从左向右看权限和内容的关系。表归中台所有，完整字段见 [002 数据模型](data-model.md)。

```mermaid
flowchart LR
    A[ai_application] --> B[application_knowledge_base]
    B --> C[knowledge_base]
    C --> D[knowledge_document]
    D -->|active_version_id| V[knowledge_document_version]
    V -->|version_id| K[knowledge_chunk]
```

先按租户、已启用应用、绑定关系及可用公开库限定范围，再检查文档没有下架且版本为当前生效版本。最终比较的是 `knowledge_chunk.embedding`。下表是当时的可检索范围，Top 5 是从中选出的候选。

| MA 已绑定库 | 生效文档 | 片段 |
|---|---:|---:|
| ma-overview · 产品概览 | 1 | 15 |
| ma-journey · 旅程 | 2 | 55 |
| ma-data · 用户与事件 | 1 | 12 |
| ma-channel · 渠道 | 1 | 42 |
| **合计** | **5** | **124** |

另一个名为 `ma` 的空库没有绑定。应用代号与库名相同不会自动建立访问关系。

**在线写入**　按追踪号检查模型调用记录。以下只读 SQL 适用于当时的测试库，记录清理后需换成新的追踪号。

```sql
SELECT app, purpose, model, status, latency_ms, input_tokens, output_tokens
FROM matrix.model_call_log
WHERE trace_id = 'ee5d8248-73a9-43d5-9f92-a6e799a684ae'
ORDER BY created_at;
```

复现时只有一行，`QUERY_EMBEDDING`、`qwen3-embedding:0.6b`、`SUCCESS`、55 ms、4 个输入 token。该表说明调用了什么模型。要查候选片段，按同一追踪号查看中台检索日志的 `hits`，或用管理端检索测试检查排名。

## 4　有概览文档，为什么没有回答

同一组四库、HYBRID、Top 5 的检索诊断如下。表中是余弦相似度，计算式为 `1 - (片段向量 <=> 问题向量)`，与排序融合分数、答案正确率是三个不同概念。

| 排名 | 命中章节 | 余弦相似度 |
|---:|---|---:|
| 1 | 收入计算规则（仅标题） | 0.34782 |
| 2 | 开启旅程 | 0.34152 |
| 3 | Message 组件统计 | 0.33546 |
| 4 | 开启旅程 | 0.32590 |
| 5 | 消息组件 | 0.32386 |

**第一处关键点在召回。** [技术标识符提取](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/ingest/Identifiers.java) 中的大写缩写规则 `[A-Z][A-Z0-9]{2,}` 至少要求三个字符。`MA` 只有两个字符，这道题没有提取出技术标识符。HYBRID 支持向量和标识符精确匹配两路，本次仅向量一路参与。各库召回后按排名融合，前五没有产品概览正文。

**第二处关键点在判定。** [SearchService L214](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/retrieval/SearchService.java#L214) 的规则可简化为下图。门槛 0.42 适用于本次无标识符的查询。

```mermaid
flowchart TD
    H["5 个候选 · 无技术标识符"] --> S{"是否至少一个片段<br/>相似度 ≥ 0.42？"}
    S -->|"本次否 · 最高 0.34782"| N["INSUFFICIENT → Java 拒答"]
    S -.->|"若通过"| P["PASS → 筛选证据并复核权限、版本"]
    P -.->|"复核有效，cloud 模式"| G["调用生成模型 → 校验引用 → 返回答案或兜底"]
    style N fill:#fff0df,stroke:#ba6414,color:#713708
```

有标识符时还要求候选合起来覆盖所有指定标识符。原查询未通过时，客服在第 7 步提前返回，后面的 `vocabularyQuery` 补充检索、`/api/v1/evidence/check`、生成和引用校验均未执行。修改生成提示词对这条路径没有作用。

## 5　自己用三分钟复查

1. 在 [客服工作台](http://127.0.0.1:5174/) 选择 MA 新会话，打开浏览器开发者工具的网络面板，发送 `MA是什么？`。查看 `chat/stream` 响应里的 `retrieve`、`rank` 和最终状态，取 `done` 中的 `requestId` 替换上方 SQL 的追踪号。对应关系为 `done.requestId → X-Trace-Id → model_call_log.trace_id`。
2. 调用管理端 `POST /api/admin/retrieval-tests`，在 `baseIds` 中传入上述四库的 UUID，保持相同四库、HYBRID 和 Top 5，逐一替换问法。管理端诊断直接指定库，不能单独证明业务应用有权限，须与客服结果核对。
3. 调试时先在 `MaRetrievalPlan.queries` 看实际问题，再在 `SearchService.result` 看 `terms / ranked / related`，最后在 `SupportChatService.answerFromEvidence` 看 `gate`。这三个断点分别定位问题改写、召回质量和拒答决策。

| 对照问法 | 当时最高相似度 | 检索判定 |
|---|---:|---|
| MA是什么？ | 0.34782 | 依据不足 |
| MA是什么 | 0.38677 | 依据不足 |
| EngageLab Automation 是做什么的？ | 0.70887 | 通过 |

**后续建议，尚未实施。** 优先验证在首次检索前识别 MA 产品别名，同时保留原问句及限定条件。长问法同时改变了术语和句式，这组对照只说明检索对问法敏感。直接降低门槛会让“收入计算规则”这样的片段过关。修复应检查产品概览正文是否进入候选、回答是否准确引用定义，以及无关问题是否仍能拒答。
