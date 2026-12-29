# 016 任务

| 任务 | 状态 | 记录 |
|---|---|---|
| T16-01 核实诊断数据来源与隐私投影 | 已完成 | trace 关联 run、model call 和 tool execution；两端 API 使用字段白名单。 |
| T16-02 增加 Runtime 与终止记录 | 已完成 | V8 增 `harness_run.runtime`、`termination`；库中历史缺值保留 NULL，管理读取投影为 `UNRECORDED`。 |
| T16-03 记录逐轮模型/上下文元数据 | 已完成 | `model_call_log` 增 `run_id`、`round_no`、`diagnostic`；UI 展示逐轮角色和上下文变化及 token。 |
| T16-04 记录工具与 MCP 脱敏诊断 | 已完成 | `harness_tool_execution` 增 `round_no`、`diagnostic`；展示工具参数结构、结果摘要及已采集 MCP 阶段。 |
| T16-05 更新管理诊断契约与页面 | 已完成 | 写入和读取均有字段白名单；既有 recent/trace API 提供 Runtime、终止原因、model rounds、tool records；双栏对比、源码相对路径和三表精确行跳转。 |
| T16-06 脱敏、历史兼容与真实验收 | 专项通过 | Java 专项 6 项、前端 build、Edge trace 重放和 390 px 检查通过；记录详见 acceptance.md。 |
