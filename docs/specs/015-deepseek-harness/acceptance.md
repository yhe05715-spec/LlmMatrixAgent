# 015 专项验收记录

## 来源与固定安装

- 官方仓库为 [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness)，固定 `dsh-v0.4.0-rc.1` / commit `a27af8b2726eccfcbdbffc1c79b5100248bb81bc`。
- 官方 npm 包 `@deepseek-ai/dsh-agent-loop@0.4.0-rc.1` 标注 MIT。仓库 `packages/core/agent-loop/src/index.ts`、`agent.ts` 已实测与固定 npm 安装包源码一致。
- Windows 本机执行 `setup-dsh.ps1`，全新 `npm ci` 安装 29 个包。锁定 Node 26.15.1 随包使用，系统 Node 24.9.0 未更改。
- 本地权限探针与官方 Agent Loop 两轮工具回放通过。探针实测网络、启动子进程和读取 Harness 目录外文件均被拒绝。此机制为 Node 权限限制，仍不等同强隔离沙箱。

## 功能与隔离

- dsh 真实模型翻译 “Good morning” 得到“早上好”；真实云端图片理解识别出红色。多轮请求在 dsh 模式下能够恢复同一会话内容。
- dsh 联网搜索实测产生 4 次模型调用，`web_search` 与 `web_fetch` 均真实成功，最终回答含已阅读来源。
- Java 与 dsh 的历史及会话 owner namespace 相互隔离。跨 Runtime 读取、删除或续聊返回 404。Java 对照翻译通过。Edge 验证默认 Java、显式切换 dsh、刷新后恢复、390 px 页面无横向溢出，并能在两种 Runtime 间切换且不串历史。
- 天气缺少和风凭据时，`get_weather` 失败安全，没有伪造天气回答。
- dsh 不可用或执行失败时不会自动降级到 Java。伪造的 shell 工具调用被拒绝；一次模拟中台模型异常只触发一次请求，没有自动重试。
- `DeepSeekHarness015Test` 最终 5/5 通过，无跳过。Agent、中台后端打包和用户端 `npm run build` 通过。
- 首次只读会话请求触发 429，已调整只读会话限制为每访客 60 次、每 IP 180 次。聊天写入限制保持每访客 10 次、每 IP 30 次。

## 本机复验

```powershell
pwsh -NoProfile -File .\scripts\setup-dsh.ps1
pwsh -NoProfile -File .\scripts\general-key.ps1 -Database test
pwsh -NoProfile -File .\scripts\local.ps1 up -Database test -Provider cloud -EnableDeveloperCenter
```

`setup-dsh.ps1 -VerifyOnly` 只运行 Node 版本与权限/两轮工具回放检查。准备依赖后在 Git Bash 中运行：

```bash
source scripts/local-env.sh
python -B tests/e2e/harness015.py --live
```

运行命令使用 `dev` 或 `test` 中与本次准备一致的数据库和凭据。已运行服务不重复启动。设置 `MATRIX_DISABLE_DSH=1` 后再用同一 PowerShell 命令启动，可关闭 dsh 并验证 Java-only。真实模型测试会产生供应商调用。脚本覆盖已验证的隔离、天气缺凭据、搜索与 Edge Runtime 切换等场景。停止服务使用 `pwsh -NoProfile -File .\scripts\local.ps1 stop`。需要完全清理时，可在项目根目录手动删除 `llm-matrix-harness/node_modules`；撤销 test 应用凭据后再删除 `.local/general-test.xml`。

## 限制与引入判断

天气供应商没有配置，未验证真实天气。当前只运行 dsh 官方 Agent Loop 与所需插件，没有启动完整官方 CLI/Web。dsh 每轮是受限 Windows 子进程，Java 仍管理凭据、访客历史、图片和 SSE。Node 权限选项不是强安全沙箱。

决策为保留本地可选实验，不升为生产默认。原因是上游仍为 `0.4.0-rc.1`，每轮子进程有额外开销，Node 权限限制也不构成强安全沙箱。Java 继续作为默认 Runtime。
