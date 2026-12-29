# 014 实施计划与当前实现

产品范围以 `spec.md` 为准。本实现采用既有 Java 服务，不增加额外运行时。通用助手由 Agent 的 `GeneralController` 提供访客入口，`GeneralAgentRuntime` 控制模型与工具循环；中台 `GeneralCloud` 执行 DeepSeek、语音及工具代理，`GeneralTools` 从注册表读取工具并通过 MCP Streamable HTTP 调用服务。应用凭据仍由现有应用鉴权层检查，应用身份不等于最终用户授权。会话所有权由访客 Cookie 派生的 owner 约束。

## 实施拆分

| 阶段 | 实施内容 | 当前证据与状态 |
|---|---|---|
| T14-01 | 模型和供应商能力检查 | `provider014.py --live` 5 项 HTTP 200。Java TTS 生成 WAV 后交 ASR 得到 Hello world；搜索和 Fetch 真实调用有两来源端到端证据。真实天气凭据与麦克风输入仍未验。 |
| T14-02/03 | Runtime、模型调用、工具循环及 SSE | `general014.py --live` 验证 Java SSE、翻译、图片、会话恢复、会话隔离、朗读、TTS/ASR 和联网工具。工具失败后恢复成功。 |
| T14-04 | 图片附件和视觉输入 | Edge 实测识别图片中的红色，刷新后会话和图片关联记录可恢复。 |
| T14-05 | MCP 天气 Server 与 Client | Java 21 MCP 构建 8/8；initialize/list/call 通过。天气未配置时安全返回 WEATHER_NOT_CONFIGURED，真实天气未验。Compose 提供 weather 服务，`scripts/local.ps1 mcp` / `stop-mcp` 管理本地进程。 |
| T14-06/07 | 搜索、Fetch、工具发现与授权 | 真实搜索并读取两个来源，出现一次失败后重试恢复。`mcp014.py --live-test-db` 运行时发现 lab014，管理台显示并授权，模型成功调用；禁用后不再调用。trace API 记录两次模型调用及工具成功。 |
| T14-08 | ASR/TTS | Java TTS → ASR 往返得到 Hello world，Edge 点击朗读通过。真实麦克风录音链路尚未验。 |
| T14-09 | 可观测性 | trace API 能呈现模型调用和工具执行结果；V7 五表已加入脱敏预览。 |
| T14-10 | 综合验收 | 关键单项已通过，但语音麦克风、真实天气和多能力组合任务未验，仍未整体验收。 |

## 约束与运行配置

V7 为通用助手创建 `general-assistant` 应用、三项初始工具和工具授权。Agent 进程读取 `GENERAL_PLATFORM_API_KEY`，平台凭据应通过 `scripts/general-key.ps1 -Database test` 或 `dev` 从管理接口签发，并写入被忽略的 `.local/general-<database>.xml`。平台侧 `DEEPSEEK_API_KEY` 属于供应商密钥。MCP Server 使用 `QWEATHER_API_HOST` 和 `QWEATHER_API_KEY`。不得把任何密钥提交到仓库。

仅运行 014 专项验证。状态和证据以 `tasks.md`、`acceptance.md` 增量更新为准。
