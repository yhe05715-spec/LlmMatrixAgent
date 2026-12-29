# 005 · 技术方案

[需求](spec.md) · [对照实验](acceptance.md)

**在 MA Agent 首次检索前做限定意图的别名归一化。** 规则只改检索问题，不存放产品答案。对照样本中中英文全称组合比只用中文全称更容易将产品定义排到首位。已验证中英文各一个真实回答。其他语言、语料和未见句式仍需独立评估。

```mermaid
flowchart TB
  U["① 客服页面 · 发送原问并展示进度"]
  A["② MA Agent · 安全检查、会话解析、意图拆分、定义别名归一化"]
  P["③ AI 中台 · 授权范围、检索、门槛、版本复核与生成"]
  V["④ Ollama + pgvector · 问题向量与文档片段"]
  M["④ DeepSeek · 证据充足后生成"]
  U --> A --> P
  P --> V
  P --> M
```

## 改动边界

1. 保留现有敏感内容拦截。复用 004 的会话解析和多意图拆分，在 [MaRetrievalPlan](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/MaRetrievalPlan.java) 对每个独立子问题判断定义意图。只对匹配完整句式的独立 MA 缩写做大小写、空格和标点规范化，禁止全局字符串替换。带其他产品、技术字段或否定条件时保留原问题。
2. 中文检索示例为“Marketing Automation 营销自动化是什么？”，英文为“What is Marketing Automation?”。词典放在 Agent 的产品配置中，保留原问和改写原因。命中时用一次归一化检索替换原查询，不默认追加模型调用。独立产品定义不拼接旧旅程限制。
3. [SupportChatService](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/SupportChatService.java) 在首轮 gate 失败时已提前返回，后置 vocabularyQuery 无法挽救该样本。使用原有 progress 事件说明改写，保留原问用于生成和存档。
4. 继续使用中台权限过滤、Top 5 和原有门槛。对定义意图，在通过门槛的候选中要求存在当前可见的产品介绍正文，排除纯标题、目录和只有操作步骤的片段。用文档元数据、标题路径及正文共同判断，不能把库名或单个固定 chunkId 当依据。生成后核对引用确实包含支撑定义的片段。多意图仍需逐项校验证据。
5. 另建 005 专项样本和诊断入口，动态读取 MA 的 effectiveBaseIds。不要修改 002 冻结集或放宽原有验收条件。业务接口核对授权和 gate，管理端只用于诊断。按同一批候选的 chunkId 核对排名，再按正文和事实人工复查答案。

## 决策依据

| 方案 | 取舍 |
|---|---|
| 限定意图的双语别名 | 本期优先。对短缩写可解释且成本低；未覆盖的新表达需加样本验证 |
| 直接降低相似度门槛 | 原问第一条是收入计算规则，调低会放行无关片段 |
| 把 MA 加入所有技术标识符 | 两字母缩写有歧义，全局规则会影响其他产品和标识符门槛 |
| 关键词全文检索或重排 | 当前第二路是标识符精确匹配。若新样本仍召回不到定义，再评估全文召回；已进入候选但持续排位靠后时再评估重排 |
| 模型改写 | 暂时不增加网络调用。出现更复杂的省略或歧义且规则无法覆盖时再对比收益和延迟 |

## 实施说明

- [产品配置](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/resources/ma-product.properties) 随 Agent 打包。更改别名、双语名称或概览路径后需重新构建。未新增 API、数据表或在线依赖。
- [MaDefinition](../../../llm-matrix-agent/component-dep/llm-matrix-agent-core/src/main/java/io/llmmatrix/agent/core/chat/MaDefinition.java) 对完整子句做 NFKC 处理和白名单匹配。仅在产品定义意图下使用全称；孤立 MA 请求澄清。多意图中定义依据与操作依据分别筛选，避免仅用概览支持操作步骤。
- 产品定义仅接受官方 HTTPS 概览路径、相应标题层级以及包含平台类别和能力描述的正文。定义问题没有合格片段时拒答。该策略依赖现行网页结构和措辞，换域名、改标题或换表述可能导致保守拒答。不能将此规则当作通用事实核验器。
- 004 会话中独立定义问题清除未完成的旧话题限制，失败时仍遵守原有提交规则。SSE 显示产品全称及改写原因，持久化历史保留原问。恢复期间输入框禁用，防止提前输入造成漏发。

### 澄清后的短回复

单独发送 MA 时，客服先询问用途还是功能配置，004 Harness 将 productChoice 和来源轮次存入现有 memory，并置 pending。刷新后，若下一条消息是“产品用途”“前者”等明确选择，则用双语全称查询，原文与 MA 上文分别传给生成端。选择成功后清除待选状态。若用户输入具体操作问题，则按该问题独立解析，不拼接旧旅程条件。无该状态时，“产品用途”本身不触发此规则。无需新增数据表。
