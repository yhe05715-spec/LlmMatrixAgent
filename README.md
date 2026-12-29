# LlmMatrixAgent

[项目展示站](https://yhe05715-spec.github.io/LlmMatrixAgent/) · [面试交互演示](https://yhe05715-spec.github.io/LlmMatrixAgent/talk.html) · 四层架构、部署指南和本地演示截图

企业 AI 能力中台与独立业务 Agent 的开发工作空间，包含知识管理、检索与生成 API、应用动态接入、通用助手和本机评测。020 本机评测中心已完成专项验收。项目仍在本地开发与分阶段验收中，尚未声明生产就绪。

**Windows 快速启动**　完成[首次准备](docs/development/getting-started.md)后，在 Git Bash 运行 `source scripts/local-env.sh`、`matrix_build`、`matrix_up`。打开[知识管理台](http://127.0.0.1:5173/) 上传公开 Markdown，再到[客服](http://127.0.0.1:5174/) 提问。默认使用本地 Ollama 选取证据并返回原文摘录，显式启用 cloud 后由 DeepSeek 组织回答。管理台没有登录保护，仅限回环地址。

[Linux 部署与备份](deploy/README.md) · [评测](evals/README.md) · [接口契约](contracts/README.md)

**先看 [极光推送客服 MVP 技术方案](docs/specs/001-jpush-support-mvp/plan.md)**，从管理台上传文档、试检索，到访客获得带出处的回答。

## 主要模块

- `llm-matrix-platform`：知识库、文档入库、检索生成、应用管理和管理 API。
- `llm-matrix-platform-frontend`：本机知识管理台、开发者诊断和评测中心。
- `llm-matrix-agent`：面向访客的独立 Agent 示例，含极光推送客服与通用助手入口。
- `llm-matrix-agent-frontend`：客服和通用助手页面，包含文本、图片与语音交互。
- `llm-matrix-mcp-server`：天气工具 MCP 示例。
- `llm-matrix-harness`：DeepSeek Harness 本地 Runtime 探测与执行示例。

| 要解决的问题 | 阅读入口 |
|---|---|
| 如何开始 | [架构总览](docs/architecture/overview.md) · [Windows 原生开发](docs/development/getting-started.md) |
| 开发和测试进度 | [任务拆解](docs/specs/001-jpush-support-mvp/tasks.md) · [验收记录](docs/specs/001-jpush-support-mvp/acceptance.md) |
| 每个服务使用什么技术、为什么选它 | [首版技术栈与理由](docs/specs/001-jpush-support-mvp/plan.md#stack) |
| 第一版交付什么，如何验收 | [需求与验收清单](docs/specs/001-jpush-support-mvp/spec.md) |
| Java 模块怎么拆，代码放哪里 | [工程目录与依赖边界](docs/architecture/project-layout.md) |
| 需求怎么新增、变更、追溯 | [需求演进台账](docs/README.md) |

## 评测中心

本机管理台入口为 `http://127.0.0.1:5173/#/developer/evaluations`。该页面只读取两份固定脱敏报告，显示报告状态和逐题结果，并支持 Trace 导航。020 专项验证覆盖真实报告、缺失或无效报告、部分失败行、返回上下文、窄屏展示、只读 API 和字段白名单。该功能不会执行评测或触发模型请求。公开版不包含早期评测原始 `report.json`、`cases.jsonl`（其中含第三方正文），保留脱敏汇总和展示所需材料。详情见 [020 方案](docs/specs/020-evaluation-center/plan.md) 与 [验收记录](docs/specs/020-evaluation-center/acceptance.md)。

本工作空间是后续开发与需求维护入口。当前范围以这里的需求条目及其技术方案为准。早期全量规划保留作历史参考，未经排期的能力不自动进入 MVP。

## 014 通用助手本地配置

014 专项进度和边界见[通用多模态 Agent](docs/specs/014-general-multimodal-agent/plan.md)及[验收记录](docs/specs/014-general-multimodal-agent/acceptance.md)。综合验收仍待完成。现有本机专项证据覆盖图片识别和刷新恢复、两来源联网阅读与失败恢复、点击朗读、合成 WAV 的 ASR→多模态/工具→TTS 组合流程，以及 MCP 工具动态发现和禁用。虚拟麦克风使用合成音频，不能代表实际设备录音；真实麦克风设备和真人听感尚未验收。

1. 启动数据库和中台，应用管理迁移 V7 后会初始化 `general-assistant` 应用和三项工具。管理端口仅监听本机。
2. 在 PowerShell 中签发通用 Agent 的平台应用凭据，并保存到本地受保护文件。数据库选项须与启动时一致。

   ```powershell
   pwsh -File scripts/general-key.ps1 -Database test
   # 或开发数据库
   pwsh -File scripts/general-key.ps1 -Database dev
   ```

   脚本只在对应文件尚不存在时写入 `.local/general-test.xml` 或 `.local/general-dev.xml`。轮换时先在应用管理接口签发新凭据，再更新本地凭据文件并重启 Agent。撤销旧凭据会立即拒绝后续中台调用。勿把明文凭据粘贴到日志或提交到版本库。
3. 平台进程通过 `DEEPSEEK_API_KEY` 使用供应商模型能力。Agent 从 `GENERAL_PLATFORM_API_KEY` 环境变量读取显式覆盖值，否则启动脚本读取 `.local/general-<database>.xml`。不要将 DeepSeek 供应商密钥放入 Agent。
4. 天气 MCP Server 运行于本机 8091。默认供应商为 QWeather，真实 QWeather 数据需给该进程配置 `QWEATHER_API_HOST` 和 `QWEATHER_API_KEY`。017 的 Open-Meteo 路径已通过本地非商用专项验收，仅在 MCP 进程显式设置 `WEATHER_PROVIDER=open-meteo` 时启用，默认不会切换。QWeather 真实凭据和生产环境尚未验收。当前 PowerShell 会话内按以下方式重启 MCP。不要把该环境变量永久设到系统或生产环境。

   ```powershell
   # 从项目根目录运行
   .\scripts\local.ps1 stop-mcp
   $env:WEATHER_PROVIDER = 'open-meteo'
   .\scripts\local.ps1 mcp
   ```

   Open-Meteo 路径用公开城市地理编码和坐标预报，结果按城市当地时间提供当前天气及未来三天，注明 GeoNames、Open-Meteo 和 CC BY 4.0。已有环境中工具描述可能仍为旧 QWeather 文案。切换后请在本机管理台工具/MCP 页面重新发现并核对描述和原有授权，确认 `get_weather` 仍为 enabled、granted。描述发生变化时，系统会自动禁用该工具，需检查并按需重新启用授权。供应商失败不静默回退或生成模拟天气。

   恢复当前 PowerShell 会话的默认 QWeather 选择并重启 MCP：

   ```powershell
   Remove-Item Env:WEATHER_PROVIDER -ErrorAction SilentlyContinue
   .\scripts\local.ps1 stop-mcp
   .\scripts\local.ps1 mcp
   ```

通用助手入口是 Agent 的 `/api/support/general/chat`，SSE 事件为 `start`、`progress`、`done` 或 `failed`。访客浏览器 Cookie 只用于派生会话 owner，不是应用凭据。应用凭据只证明 Agent 服务身份，工具授权及访客会话归属仍分别执行校验。平台通用能力契约见[platform.yaml](contracts/openapi/platform.yaml)。Agent 端点见 [agent.yaml](contracts/openapi/agent.yaml)，本机工具管理端点见 [platform-admin.yaml](contracts/openapi/platform-admin.yaml)。

## 已验证边界

020 本机评测中心专项验收已通过，具体覆盖见上文。017 的 Open-Meteo 本机非商用专项已通过，QWeather 真实凭据和生产环境未验。014 综合验收、实际麦克风设备、真人听感及部署仍待验收。管理台没有登录保护，仅限本机回环访问。应用凭据只证明 Agent 服务身份，不代表终端用户授权。

## 许可

本仓库自有代码按 MIT 许可发布，见 [LICENSE](LICENSE)。第三方组件、素材和数据仍受其各自许可约束，原有许可声明应予保留。
