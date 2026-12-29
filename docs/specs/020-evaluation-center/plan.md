# 020 简要技术方案

管理端前端增加评测中心 Tab，通过开发者诊断 API 拉取两份固定报告；每批分区呈现 summary 与逐题行。Trace 字段复用现有开发者 trace 详情导航，页面返回后保持报告上下文，手动刷新重新读取。

服务端只读 `.local/eval019.json` 与 `.local/eval019-weather.json`，单文件上限 128 KiB，验证 schema 2 后投影 019 snake_case 字段白名单。按文件状态给出 `ready`、`partial`、`missing` 或 `invalid`，单份报告故障不会影响另一份报告的 HTTP 200 响应。缺少 `cases` 时按固定批次配置推导。响应使用 `Cache-Control: no-store`。`error: failed` 仅用于单行请求错误。不得加入执行评测、重新生成、路径参数、扫描目录或归档能力。

仅本机管理 API 和前端验收。页面入口为 `http://127.0.0.1:5173/#/developer/evaluations`。以缺文件、错误 schema、部分行失败和真实 Trace 回跳作为本期场景，不产生新模型或工具调用。专项验收已覆盖这些场景及响应边界。
