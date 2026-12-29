# 跟着一次请求学习 LLM Matrix

[离线学习台](index.html) · [操作练习](guide.md) · [开发者中心](http://127.0.0.1:5173/#/developer)

## 00 · 项目全景

从中台的数据模型查看业务表与 Flyway 表，然后沿 `ai_application → application_knowledge_base → knowledge_base` 走一遍。应用绑定解决检索范围，文档版本解决当前可见状态，会话执行解决回复恢复。相邻模块可以通过表外键或关联号连接。先说出这三种关联各自解决什么问题。[主架构图](../architecture/overview.md)

## 01 · 文档入库与发布

上传一份测试 Markdown，复制任务编号，在「入库追踪」看状态与变化。观察 `knowledge_ingestion_job.expected_revision`、`knowledge_document.active_version_id` 和目标版本的切片数量。沿 `IngestionService.upload`、`IngestionWorker.process` 到 `IngestionService.publish` 阅读。练习解释新版本失败后为什么旧版仍可检索。

## 02 · Embedding 与切片

从入库任务对照切片数、向量维度、模型调用批次。源码里 `MarkdownSplitter` 生成用于展示的正文和用于向量化的文本，`IngestionWorker.embed` 处理批次与校验。练习解释向量维度变化时为什么需要重新建立索引。可在离线学习台查看带标题路径的示例。

## 03 · 混合检索与排序

用现有「检索测试」固定同一个库和问题，比较向量、标识符和混合模式。沿 `SearchService` 检查候选筛选与融合。记录排名、候选内容和是否足以支持回答。复述权限过滤应该在排序和证据验证的哪些位置发生。

## 04 · Prompt 与模型调用

用「Agent 执行」选取 `retrieve`、`check` 和 `generate`。从 `SpringAiGenerationClient` 理解实际模型输入包含问题、选用上下文、证据和输出格式要求。用 `EvidencePolicy` 对照引用规则。练习解释为什么生成完成且 JSON 合法，仍要验证引用的生效版本。

## 05 · SSE 流式响应

在浏览器 Network 查看推送事件顺序，对比开发者中心的已提交阶段。读 `SupportChatController` 里进度事件、结果提交与 `done` 发送的时序。用同一个关联号确认网络事件和运行记录对应。复述用户能看到的阶段与模型调用开始、结束之间的关系。

## 06 · 会话管理

先在客服问「如何创建一个自动化旅程？」，再从执行页面点进「会话记忆」。查看 `procedure`、`topic` 和来源轮次。再切换到发布旅程，观察槽位如何随提交改变。练习说明浏览器回看历史与服务端结构化记忆各承担什么职责。[会话设计](../specs/004-harness-session/plan.md)

## 07 · Harness 执行与恢复

对一轮问答标出 `sessionId`、`turnId`、`traceId` 和 revision。读 `HarnessStore` 中的执行登记与提交规则。练习推演断网发生在结果提交后、浏览器收到 `done` 前时，如何判断能否直接取回结果。

## 08 · RAG 效果评测

选一个问题，先记录期望引用的小节，再对照候选召回、校验通过的证据和最终引用。最后才看答案是否覆盖意图。练习分别写下召回失败、过滤失败与生成失败的判断条件。单次模型耗时和召回数量属于观测数据，不能代替质量判断。[评测目录](../../evals/README.md)

## 09 · 真实故障复盘

打开离线学习台的 MA 修复前案例。解释为什么无上下文的「第二步」会召回多个阶段标题，为什么模型根本没被调用。再对照修复后实测中的两条正文。作为面试练习，复述现象、数据证据、修复点与验证结果。[008 验收](../specs/008-ma-journey-follow-up/acceptance.md)
