# 015 技术计划与本机操作

## 固定版本与接入方式

官方源为 [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness)，固定标签 `dsh-v0.4.0-rc.1`，commit `a27af8b2726eccfcbdbffc1c79b5100248bb81bc`。官方包 `@deepseek-ai/dsh-agent-loop@0.4.0-rc.1` 标注 MIT。已核对官方仓库 `packages/core/agent-loop/src/index.ts`、`agent.ts` 与 npm 安装包源码一致。

本地 `llm-matrix-harness/worker.mjs` 组合官方 Agent Loop、Cordis 和平台桥接插件，不运行完整 CLI 或 Web UI。`DeepSeekHarnessRuntime` 每轮启动一个 Node 子进程，Node 为官方 agent loop、工具注册与调度提供执行框架。进程内仅有本轮上下文，不持久化用户历史；Java 仍保存凭据、会话、图片附件、SSE 和审计数据。dsh 当前仅可使用 `get_weather`、`web_search`、`web_fetch` 三个已授权的只读工具，没有终端或任意文件操作工具。

Windows 使用锁定依赖和随 npm 包提供的 `node-win-x64@26.15.1`。不更改系统 Node 24.9.0。Node 进程仅接收 `SystemRoot` 环境变量，使用 `--permission --allow-fs-read=.` 限制到 Harness 目录读取，并关闭网络、文件写入、子进程、Worker 和 Addons 权限。该 Node permission 机制提供纵深限制，不应描述为强安全沙箱。

## 启动与关闭

PowerShell 7.4+ 从项目根目录安装固定依赖并执行权限探针和离线两轮工具回放：

```powershell
pwsh -NoProfile -File .\scripts\setup-dsh.ps1
```

`setup-dsh.ps1 -VerifyOnly` 可跳过 npm 安装，仅重跑本机 Node 版本、权限探针和模拟工具循环检查。为测试数据库签发并保存独立凭据到 `.local/general-test.xml`：

```powershell
pwsh -NoProfile -File .\scripts\general-key.ps1 -Database test
```

确认 test 数据库中台可用后，用 PowerShell 启动 test 环境和开发者中心，不重复启动已运行服务：

```powershell
pwsh -NoProfile -File .\scripts\local.ps1 up -Database test -Provider cloud -EnableDeveloperCenter
```

云端启动时自动将 `llm-matrix-harness` 作为 Agent 本机 Runtime。通用助手界面默认 Java，可通过执行引擎控件切到 DeepSeek Harness。当前 Runtime 选择保存在当前浏览器页签的 `sessionStorage`，历史由平台按不同 owner namespace 隔离。关闭时使用 `matrix_stop`。

关闭 dsh 并以 Java 方式启动：

```powershell
$env:MATRIX_DISABLE_DSH = '1'
pwsh -NoProfile -File .\scripts\local.ps1 up -Database test -Provider cloud -EnableDeveloperCenter
Remove-Item Env:MATRIX_DISABLE_DSH
```

`MATRIX_DISABLE_DSH=1` 仅关闭 Agent 的 dsh Runtime，不关闭模型服务。切换 Runtime 后加载各自独立会话列表，dsh 失败不会自动改用 Java。只读会话接口的限制为每访客 60 次、每 IP 180 次；聊天写入仍为每访客 10 次、每 IP 30 次。

## 专项复验

```bash
python -B tests/e2e/harness015.py --live
```

该脚本只访问本机通用助手、中台诊断 API 和本机 Edge。使用真实模型会产生供应商调用。测试数据应使用合成内容，不发送密钥或机密。

试验结束后在 PowerShell 停止本地服务。需要移除已安装的 Runtime 文件时，可在项目根目录用资源管理器手动删除 `llm-matrix-harness/node_modules`。若不再保留 test 凭据，先在中台撤销对应应用凭据，再手动删除 `.local/general-test.xml`。不要删除源文件 `llm-matrix-harness/worker.mjs` 或锁文件。

## 引入判断

当前采用方式只运行官方 Agent Loop 核心与必要官方插件，不采用完整 dsh CLI/Web 运行时。该版本仍为 `0.4.0-rc.1`，每轮子进程带来额外启动开销，Node 权限边界也不是强沙箱。因此保留为本地可选实验，不提升为生产默认；Java Runtime 保持默认和对照路径。
