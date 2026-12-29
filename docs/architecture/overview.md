# 系统架构总览

**当前基线 · 001 本地验收**　一个企业独立部署一套。管理台负责知识发布，访客通过客服获取有出处的回答。下图展示在线问答。

![四层在线问答架构](../specs/001-jpush-support-mvp/assets/极光推送客服-四层架构.png)

| 边界 | 职责和依赖 |
|---|---|
| 用户入口 | 管理台从本机直达文档列表，处理成功自动发布。访客页只访问客服 |
| 客服应用 | 管理会话、澄清与证据判断。先调用检索，再按需请求生成 |
| AI 中台 | 知识服务与模型网关同进程。入库和提问共用向量模型，标识符与向量结果通过 RRF 融合 |
| 资源 | 中台独占 PostgreSQL、pgvector 和模型凭据。Ollama 负责向量化、私有测试和 local 模式的公开生成，DeepSeek 仅处理获准公开的上下文 |

[接口契约](../../contracts/README.md) · [数据模型](data-model.md) · [工程边界](project-layout.md) · [本期方案与取舍](../specs/001-jpush-support-mvp/plan.md) · [本地运行](../development/getting-started.md)

后续架构变化更新本页，已验收的历史方案保留原决策。
