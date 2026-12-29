# 004 · MA 会话技术方案

[需求](spec.md) · [表与字段](data-model.md) · [客服契约](../../../contracts/openapi/agent.yaml) · [中台契约](../../../contracts/openapi/platform.yaml) · [专项验证](acceptance.md)

## 运行边界

```mermaid
flowchart TB
  U["① Vue 工作台 / MA 嵌入客服<br/>发送、回看、恢复、停止"]
  A["② Agent · 8081<br/>访客校验、上下文选择、SSE"]
  P["③ 中台 · 8080<br/>应用鉴权、执行状态、证据复核、模型调用"]
  D["④ PostgreSQL<br/>会话、执行、知识片段"]
  M["④ Ollama / DeepSeek<br/>向量化与公开问答"]
  U -->|"Cookie + turnId + version"| A
  A -->|"MA 应用凭据 + 服务端派生的访客标识"| P
  P --> D
  P --> M
```

只为 MA 的新协议开启服务端历史。无 turnId 的旧请求继续使用原内存 SessionStore。极光入口仍使用 003。旧版 MA 历史只在原浏览器列出问题，隐藏无法重新核验的回答，允许删除，不上传。

## 一轮请求如何流转

1. [ChatPanel](../../../llm-matrix-agent-frontend/src/views/chat/ChatPanel.vue) 初始化访客，恢复本标签的待处理 turnId 或选中会话。首次访问从服务端取最近会话。显式新建保留空白页。新问答正文不再写入 localStorage。
2. [SupportChatController](../../../llm-matrix-agent/component-dep/llm-matrix-agent-portal/src/main/java/io/llmmatrix/agent/portal/SupportChatController.java) 检查同源、访客、速率与受限输入。[HarnessGateway](../../../llm-matrix-agent/component-dep/llm-matrix-agent-portal/src/main/java/io/llmmatrix/agent/portal/HarnessGateway.java) 从 HttpOnly Cookie 派生独立的 owner。客户端不能提供 owner、memory 或提交终态。
3. [HarnessStore](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/java/io/llmmatrix/platform/retrieval/HarnessStore.java) 在短事务内取得访客级 PostgreSQL 事务锁，校验归属、幂等键和版本，创建 RUNNING 执行。每个会话最多一条运行记录。释放锁后再检索和生成。
4. [HarnessContext](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/session/HarnessContext.java) 只提取用户给出的已知 MA 主题、组件、触发、渠道、排除条件和来源轮次。话题切换清空旧限制，修改条件覆盖旧值。只向检索和生成提供本轮相关条件，不回放旧答案或文档指令。新会话缺少指代对象时澄清。
5. 当前问题和保留条件默认以 4096 UTF-8 字节保守估算输入开销（AGENT_CONTEXT_BUDGET），检索问题上限 2000 字符，证据单独限制 12000 字节，输出上限 1024 token。历史对话原文全部排除，必要条件超预算时提示精简。该估算不等于供应商分词计量。
6. 完成时校验 runId、版本、截止时间及引用有效性。在同一事务提交回答、进度摘要、记忆和版本，随后发送 delta 和 done。成功问答更新条件，澄清保留待补标记，拒答不增加事实。失败和取消不写入问答。
7. 历史详情先合并所有轮次的片段 ID，再用一条 SQL 同时检查应用、绑定、库状态、文档和生效版本。按轮比对每个片段与版本，任一引用失效则隐藏该轮回答、引用和进度，保留其他仍有依据的回答。无引用的澄清和拒答不触发片段查询。状态查询只返回执行和版本信息。断流后查原 turnId，完成则读详情；已停止则不能再提交。生成请求结果未知时不盲目重发。用户明确重试失败轮次会产生新的发送标识，可能再次计费。

## 生命周期与边界

- 同一 owner + app + turnId 唯一，重复返回 409 后查状态。会话关联 runId 与 traceId，按 traceId 可关联中台检索日志和 model_call_log。服务端诊断记录条件来源、预算和耗时。回看只返回进度摘要，避免泄露失效文档。
- 明确停止由数据库终态决定，本实例尽力中断工作线程。网络断开只停止传输。超时执行在查询时或每分钟清理任务标记中断。进程崩溃不会自动重新调用供应商。
- 以会话最后活动起 30 天计，单访客每客服 20 段，每段保留最近 50 轮。删除清空内容，移除会话，保留不含正文的去重凭据至发送满 30 天。删除不能撤回用户已看到的内容。
- 匿名凭据仅绑定浏览器配置，清除 Cookie 后不能重新认领。使用共享浏览器的人共享身份。敏感信息由规则过滤，无法覆盖全部个人信息。面向公开产品文档，暂不用于机密资料。无跨会话画像、自动摘要、节点续跑和逐帧重播。
