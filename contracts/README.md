# MVP 接口契约

**002 联调契约** [方案](../docs/specs/002-multi-knowledge-base-ma-agent/plan.md) · [数据模型](../docs/architecture/data-model.md)

| 调用方 | 契约 | 调用规则 |
|---|---|---|
| 本机管理页 | [platform-admin.yaml](openapi/platform-admin.yaml) | 无登录态，仅限本机。文档和任务使用 baseId，检索测试使用 baseIds。写请求使用同源 Origin 及 X-Matrix-UI: admin，不能将该头当作身份凭据 |
| 客服后端 | [platform.yaml](openapi/platform.yaml) | 应用 Bearer 凭据；只实现非流式聊天子集，禁止透传供应商地址 |
| 访客页 | [agent.yaml](openapi/agent.yaml) | 首条消息省略 sessionId，后续同时携带返回的 ID 与浏览器 Cookie。新建会话清空本地上下文 |

## 联调约定

服务端生成 requestId，跨服务透传 traceId。客服应用只允许 public-chat，隔离测试只允许 private-test。访客首次成功获得会话后复用浏览器标识，新会话不重置限流计数。

所有响应携带 X-Request-Id。业务接口直接返回对象，错误返回 code、message、requestId。聊天兼容端点保持原生 error 外形。400 INVALID_REQUEST、403 FORBIDDEN、404 NOT_FOUND、409 STATE_CONFLICT、413 TOO_LARGE、415 UNSUPPORTED_MEDIA、429 RATE_LIMITED、503 UNAVAILABLE。客服问答 503 返回带状态的回答体。未知或跨访客会话统一 404。401 只用于服务凭据。实施时按调用方导出 Springdoc 描述，验证接口、示例和错误路径。

- 上传每个文件一次 multipart 请求，示例字段 title=推送 API、sourceUrl=https://docs.jiguang.cn/jpush/server/push/rest_api_v3_push、platform=Server、file=push.md。返回 documentId、versionId、jobId。202 轮询，200 表示复用。仅显式重新导入下架内容时设置 reimport=true。
- 试检索示例 `{"query":"registration_id","mode":"HYBRID","topK":5}`。检索结果仅含生效片段，空列表为正常结果。证据复核逐项验证片段和版本归属，任一无效返回 valid=false。
- 客服首问 `{"question":"怎样向两台设备推送？"}`。证据不足与需要澄清返回 200。ANSWERED 必须附来源。服务故障不伪装成无依据。


[002 设计快照及兼容规则](002/README.md)

## 002 客服事件流

工作台与嵌入页均 POST /api/support/chat/stream，JSON 请求字段与 /api/support/chat 一致。按 [Agent OpenAPI](openapi/agent.yaml) 中 x-sse-events 解码事件。禁用代理缓冲，保留 Cookie。流内 error 与缺失 done 的断流均视为未完成，请勿自动重放 POST。

[010 本地开发者诊断接口](openapi/developer.yaml) 使用管理端口，启动时显式开启。

016 在现有 `/api/admin/developer/recent` 与 `/api/admin/developer/traces/{id}` 响应中增加脱敏 Runtime、轮次、工具和终止诊断字段，不增加公开诊断端点。详见 [developer.yaml](openapi/developer.yaml)。

[012 应用管理和凭证接口](openapi/application-access.yaml) 说明创建应用、启停、签发、轮换与撤销。

[014 通用 Agent 中台接口](openapi/platform.yaml) 中 `/api/v1/general/*` 仅供持有应用凭据的 Agent 服务调用，包含模型、工具、附件和语音代理。应用凭据证明调用应用身份，不代表访客或最终用户授权。工具可用范围由应用工具授权决定，Harness owner/run 归属仍由服务端校验。

015 的公开 Runtime 选择和能力发现见 [agent.yaml](openapi/agent.yaml) 的通用助手 `runtime` 字段与 `/api/support/general/capabilities`。省略 Runtime 时为 Java。中台内部 dsh 工具目录见 [platform.yaml](openapi/platform.yaml) 的 `/api/v1/general/catalog`。
