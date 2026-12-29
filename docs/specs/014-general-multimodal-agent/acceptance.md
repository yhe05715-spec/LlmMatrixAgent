# 014 专项验证记录

## 已有证据

- `python -B tests/e2e/provider014.py --live`：供应商接口 5 项 HTTP 请求均为 HTTP 200。
- Java Agent → `/api/support/general/chat` → Java 平台 → 云模型翻译 `hello` 返回 `你好`，SSE 有 `start`、`progress`、`done`。当前 SSE 进度实时发送，最终正文在 `done` 中整段返回。
- `python -B tests/e2e/general014.py --live`：Edge 验证图片识别出红色，刷新后会话和图片关联恢复，点击朗读可用；上传含英文 “Good morning” 的图片后，首轮翻译为“早上好”，次轮只发送文字仍能还原原图文字 “Good morning”。Java TTS→ASR 得到 Hello world。天气缺凭据时安全失败。真实联网搜索并阅读两个来源，遇到一次失败后恢复。
- `python -B tests/e2e/mcp014.py --live-test-db`：测试中台启动时配置 `MCP_ALLOWED_ORIGINS=http://127.0.0.1:8091,http://127.0.0.1:18091`。运行时发现测试 MCP Server `lab014`，Edge 工具页可见，授权后模型调用成功，trace API 记录两次模型调用和工具成功。禁用后不再调用。
- `python -B tests/e2e/voice014.py --live`：以合成音频输入到 Edge 虚拟麦克风，未使用用户实际麦克风。录音转成 16 kHz PCM WAV 后执行 ASR，再进行图片红色识别、无天气凭据的 `get_weather` 安全失败、联网搜索和阅读来源，最终执行 TTS。组合链路通过。
- `General014Test` Maven 测试 3/3 通过，覆盖重复工具调用、陌生 URL 拒绝和 8 轮执行预算。
- 开发者中心对五张新增表的预览请求均返回 HTTP 200，响应未输出 `data` 或 `endpoint` 字段。
- Edge 开发者中心最近执行页可看到含 `get_weather` 的执行记录和进度步骤。390 px 宽度的通用助手页面未出现横向溢出。
- 凭据隔离验证：通用应用凭据访问 `/api/v1/retrievals` 和 `/v1/chat/completions` 均 403；MA 应用凭据访问 `/api/v1/general/model` 和 `/api/v1/general/tool` 均 403。
- 前端和后端构建已通过。天气 MCP 独立 initialize/list/call 验证通过，未配置天气供应商时返回 `WEATHER_NOT_CONFIGURED`。

## 尚未验证与边界

- 真实天气供应商配置及天气结果尚未验收。当前已验证缺少 QWEATHER 配置时安全失败，不代表真实天气链路可用。
- 用户实际麦克风、实际设备音频录制和设备播放体验尚未验收。voice014 使用合成音频与虚拟麦克风。
- 部署环境尚未验收。
- 以上合成输入组合覆盖语音、图片、工具和 TTS，但不能替代真实设备、真实天气与部署验收。

本轮没有运行 001 回归或其他迭代评测。所有结果按对应专项命令记录，未将未执行项描述为通过。
