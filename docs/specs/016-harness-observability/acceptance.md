# 016 专项验收记录

## 已验证

- Java trace `85b59758-a551-4c2f-9418-9403c138fbc2` 与 dsh trace `746bb6cf-3348-436b-96a5-e0bd3ae75d3e` 可由 `python -B tests/e2e/observability016.py 85b59758-a551-4c2f-9418-9403c138fbc2 746bb6cf-3348-436b-96a5-e0bd3ae75d3e` 免费重放。不要带 `--live`，该标记会生成新模型调用并收费。
- 两条 trace 各含两轮模型调用。脱敏上下文记录呈现 `system`、`user` 到后续增加的 `assistant`、`tool` 角色变化。
- 两个 Runtime 均尝试 MCP 通信，因本机没有天气服务凭据，工具调用失败。最终模型返回 ANSWER 状态只表示执行完成，不代表天气工具或真实天气查询成功。
- Java 6 项专项测试通过。管理端前端 build 通过。Edge 重放验证双栏对比、卡片宽度不超过 390 px，以及 `harness_run`、`model_call_log`、`harness_tool_execution` 三表各自精确跳转至单行。
- 自动化夹具覆盖历史缺字段、缺 token、缺 MCP 阶段、失败终止，以及管理头、转发头、非法 Origin、8080/8081 端口隔离和未知 trace。
- 管理端对 V8 诊断写入和读取分别应用字段白名单。管理 API 对历史 payload 未记录的 Runtime 输出 `UNRECORDED`；数据库历史缺字段未被伪造或回填。凭据与原始提示词、推理和回答正文未进入诊断响应。

## 限制

- 本地天气供应商未配置，因此只验证 MCP 连接初始化和缺配置安全失败，没有验证真实天气。
- 验收仅覆盖 016 诊断增量，没有运行其他迭代回归。
