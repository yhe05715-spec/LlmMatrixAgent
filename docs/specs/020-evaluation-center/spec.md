# 020 · 本机评测中心

## 目标与范围

在本机开发者中心增加“评测中心”Tab，只读显示 019 两份固定评测报告：baseline (`.local/eval019.json`) 与 weather (`.local/eval019-weather.json`)。页面支持按批查看工具提议/实际下发/任务通过、工具成功率、token（缺值显示未记录）、完成请求中位时延、逐题检查及 Trace 跳转与返回，并提供手动刷新。

只读 `schema: 2` 报告，不启动评测、不调用模型。没有运行按钮，不允许请求自选路径、目录扫描或归档。

## 接口

新增本机管理只读接口 `GET /api/admin/developer/evaluations`，返回 `{reports:[...]}`。每项 `id` 固定为 `baseline` 或 `weather`，状态为 `ready`、`partial`、`missing` 或 `invalid`。合法报告可有 ISO `started`、`cases` 和行数组。行字段采用 019 snake_case 白名单。缺少 `cases` 时按固定批次配置推导。每个文件独立读取且大小上限为 128 KiB。响应设置 `Cache-Control: no-store`。

## 安全边界

只读取上述两个固定文件，限现有本机管理端访问。每份报告独立返回，缺文件为 `missing`，校验、解析或读取异常为 `invalid`，两者仍包含在 HTTP 200 的 `reports` 中。错误详情 `{error:"failed"}` 仅用于单行请求错误，不返回文件路径、异常文本或原始内容。接口不返回原文、正文、Cookie、引用 URL、私有工具参数或其他任意文件信息。
