# LLM Matrix 数据流练习

[打开交互学习台](index.html) · [工程学习手册](handbook.md) · [打开中台开发者中心](http://127.0.0.1:5173/#/developer)

## 先练「第二步怎么做」

先在「MA 问答」切换修复前后，尝试用三句话说出浏览器传什么、哪张表恢复流程、为什么有向量化却没有生成调用。然后在页面点击相关表核对字段与约束。会话版本用 `harness_thread.revision` 判断，轮次执行用 `harness_run.turn_id` 查找，模型调用可用 `trace_id` 对照。

要用自己的数据练习，可在 MA 客服新开一段测试会话，依次问「如何创建一个自动化旅程？」和「第二步怎么做」。复制回答底部的关联号，在仓库根目录用 PowerShell 导出。脚本复用项目的本地数据库配置，默认查询 `test`，如实际应用连接开发库可附加 `-Database dev`。

```powershell
pwsh -File scripts/export-learning-snapshot.ps1 -TraceId YOUR_TRACE_UUID > .local/trace.json
```

在「本地诊断」导入 JSON。先预测 `QUERY_EMBEDDING` 与 `PUBLIC_CHAT` 各有几条，再核对结果。会话已清理时，部分执行元数据仍可能可见，问答状态和引用数可能显示为空。导出的记忆字段名称属于当前会话版本。

## 再练 Markdown 入库

把测试 Markdown 上传到自己的测试知识库，从文档详情复制任务编号，或从上传响应中读取 `jobId`。处理完成后导出任务快照。

```powershell
pwsh -File scripts/export-learning-snapshot.ps1 -JobId YOUR_JOB_UUID > .local/job.json
```

先比较 `version_no`、`version_is_active` 和 `chunk_count`。在更新版本发布前，`knowledge_document.active_version_id` 仍可能指向前一版。版本发布确认看 `version_is_active`。处理成败看任务状态。一个版本历史上成功，也可能因为更新或下架而不再生效。

## 独立复述

- SSE 在返回 `done` 前，数据库已经提交了哪些数据？中途断线如何查回结果？
- 为什么操作上是更新原文，数据库里却新增版本和任务？事务提交失败时会看到什么？
- `model_call_log` 与 `harness_run` 如何关联？为什么知道模型调用成功，仍不能判断答案正确？

[中台 001 字段字典](../architecture/data-model.md) · [应用授权增量](../specs/002-multi-knowledge-base-ma-agent/data-model.md) · [会话字段字典](../specs/004-harness-session/data-model.md)

维护 schema 快照时，在仓库根目录运行下面命令，可将已迁移的本地表结构重新导出到学习页。

```powershell
$schema = & ./scripts/export-learning-snapshot.ps1 -Schema
("window.learningSchema = " + ($schema -join [Environment]::NewLine) + ";") | Set-Content docs/learning/schema.js -Encoding utf8
```

中台开发者中心可以直接查询本机数据。启动平台时给现有 scripts/local.ps1 命令追加 -EnableDeveloperCenter。示例使用 test 库和现有云模型配置。

```powershell
pwsh -File scripts/local.ps1 -Action platform -Database test -Provider cloud -EnableDeveloperCenter
```

已运行的中台可先用 -Action stop-platform 停止，再用上面的方式启动。
