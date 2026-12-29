# 002 设计快照 · 以 ../openapi/ 为现行接口

[管理端](platform-admin.yaml) · [中台](platform.yaml) · [客服](agent.yaml) · [规格](../../docs/specs/002-multi-knowledge-base-ma-agent/spec.md)

基于 [001 现行接口](../openapi/) 的完整候选快照。三份文件已通过 OpenAPI 3.0.3 结构校验。实施中详情、片段、任务、重试、下架也支持 baseId 查询参数。现行契约见 [openapi](../openapi/)。

| 调用 | 规则 |
|---|---|
| GET /api/admin/bases、POST /api/admin/bases、PUT /api/admin/bases/{id} | 小规模全量列表，前端筛选。新建启用，更新带 revision，编码不可改 |
| GET /api/admin/applications、PUT /api/admin/applications/{id}/bases | 整体替换，空数组清空。只能新增启用库，既有停用库可保留 |
| POST /api/admin/imports/url | 指定 baseId、url、reimport。重复 200，异步 202，沿用 Job 查询。下架后必须显式重新导入 |
| 文档上传和列表、管理检索测试 | 新界面必传 baseId 或 baseIds。兼容旧版省略时仅指原极光库，缺失原库返回 404，不回退到全部 |
| POST /api/v1/retrievals | 省略 baseIds 使用凭据授权集合，显式空数组 400，超范围 403，无可用库返回空命中。证据复核按片段反查授权，不信任传入的库信息 |
| POST /api/support/chat | agent 省略为 jpush，ma 使用独立密钥。禁止客户端指定 appCode。Citation 的 baseId、baseName 由服务端补齐，引用编号按数组从 1 开始 |

本机管理保留 Host、端口、Origin 与 X-Matrix-UI 校验。失败响应沿用 code、message、requestId。状态冲突 409，非法 URL 400，内容超限 413，不支持类型 415，外部服务不可用 503。
