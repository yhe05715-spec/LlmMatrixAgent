# 020 专项验收记录

专项验收通过。`EvaluationReports020Test` 3/3 通过，管理端 `npm.cmd run build` 通过，`python -X utf8 -B tests/e2e/evaluation020.py` 的 Edge 验收通过。

Edge 验收覆盖真实 8+4 评测报告、baseline/retest 展示、检查项/指标/input token、刷新、直达入口、Trace 跳转返回并保留批次题目、模拟 partial/missing/invalid/缺计量/失败行、390px 面板、访问边界、仅 GET 以及忽略 path 参数。验证了 `no-store`、固定批次和行字段白名单。没有触发付费请求，也没有运行其他迭代。

接口每个报告独立返回 HTTP 200 中的 `ready`、`partial`、`missing` 或 `invalid` 状态。实现每份文件最多读取 128 KiB，`cases` 缺少时从固定批次配置推导。`error: failed` 仅用于单行请求错误。
