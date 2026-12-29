# 016 技术方案与实现状态

V8 已在现有诊断链路实现，不新增端点。开发者中心使用本机管理 API 对照 Java 和 dsh 的真实执行，并通过白名单投影、诊断 JSON 和数据行精确跳转解释 trace。

## 数据和接口

- `harness_run` 记录 `runtime` 和白名单 `termination`。
- `model_call_log` 记录 `run_id`（外键 `harness_run.run_id`，删除运行记录时置空）、`round_no` 和脱敏 `diagnostic` JSON。
- `harness_tool_execution` 记录 `round_no` 和脱敏 `diagnostic` JSON。
- `/api/admin/developer/recent` 的 run 行增加 Runtime。`/api/admin/developer/traces/{id}` 的 run 行包括 Runtime、终止原因、model rounds 和 tools。
- `rounds` 包含模型调用及 token。`tools` 含执行 ID、工具名、状态、耗时和白名单诊断摘要。Runtime 无数据时使用 `UNRECORDED`。未上报 token、MCP 阶段或终止原因显示未记录。

界面双栏呈现 Runtime 和执行过程，可见每轮角色/上下文变化、token、工具参数结构和结果摘要、MCP 通信阶段、结束原因。来源相对路径帮助解释字段来处；`harness_run`、`model_call_log`、`harness_tool_execution` 均可精确跳转到对应单行记录。诊断 JSON 的原始列不直接透传，API 与 UI 只显示字段白名单。

## 安全边界

仅在显式启用的本机管理端访问。接口校验管理头、转发头和 Origin，回环服务端口隔离。响应不含原始提示词、模型推理、最终回答正文、工具参数值、完整结果、附件数据或凭据。旧数据及模拟缺字段只显示未记录，不合成历史执行。

## 验证入口

本地真实 trace 可免费重放：

```bash
python -B tests/e2e/observability016.py 85b59758-a551-4c2f-9418-9403c138fbc2 746bb6cf-3348-436b-96a5-e0bd3ae75d3e
```

重放命令不得带 `--live`。单独传入 `--live` 会生成新模型请求并产生收费调用。不要重复生成 trace 来查看已留存记录。
