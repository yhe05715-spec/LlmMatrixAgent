# 002 · 部署与回退配置核对（T4/T6，2026-12-28）

[任务](../../tasks.md) · [验收](../../acceptance.md) · [方案](../../plan.md) · [部署手册](../../../../../deploy/README.md)

**结论**　`deploy/` 的安全边界（管理端口仅回环、数据库与 Ollama 不映射宿主机、Caddy 仅 `public` profile、MA 与私有密钥分离）静态核对**通过**；plan 第 4 节的上线与回退顺序此前**未写入**部署手册，本轮已补进 `deploy/README.md` 的「发布顺序（002 起）」「回退顺序（002 起）」两节，并补 `search_path = matrix, public` 部署约定。发现 **1 项高优先级配置缺陷、2 项中优先级风险与 3 项低优先级改进点**，均只记录、未改动 `compose.yaml`、`init-db.sh` 等配置。

本记录对应任务量表中的部署与回退核对项（来件编号 T4/T6）；在 002 任务书里落在 T02-06 的「更新脚本、环境样例和部署说明，核对 Compose」与 plan 第 4 节。未修改业务代码、`compose.yaml`、`tasks.md`、`acceptance.md`。

## 1　范围与方法

| 项 | 内容 |
|---|---|
| 核对对象 | `deploy/compose.yaml`、`deploy/Caddyfile`、`deploy/deploy.sh`、`deploy/backup.sh`、`deploy/init-db.sh`、`deploy/.env.example`、`deploy/README.md`、`.dockerignore`、两份 `Dockerfile`、平台 `application.yml` |
| 方法 | 静态阅读 + 脚本化断言（YAML 解析 compose，正则校验端口/profile/环境变量/脚本分支/文档关键字） |
| 脚本 | `.local/deploy-check-20261228/static_check.py`（被 `.gitignore` 忽略，不入库） |
| 执行结果 | 39 项断言：PASS 37，FAIL 2（两项均为 `init-db.sh` 未设置 `search_path`，见第 4 节 P1-1） |
| 未执行 | `docker compose config`、`bash -n`、镜像构建与健康检查。本机无 Docker CLI、无 Git Bash（仅存在 WSL 的 `bash.exe` 且未安装发行版），按 002 约定不在 Windows 做 Linux 部署验收 |

## 2　安全边界核对

| 检查项 | 期望 | 实测 | 结论 |
|---|---|---|---|
| 数据库暴露面 | 不映射宿主机端口 | `db` 服务无 `ports`，仅 `postgres_data` 卷与初始化脚本 | PASS |
| Ollama 暴露面 | 不映射宿主机端口 | `ollama` 无 `ports`，仅 `ollama_data` 卷，`profiles: ["ollama"]`，`OLLAMA_NO_CLOUD=1` | PASS |
| 中台 SDK 端口 | 仅回环 | `127.0.0.1:${PLATFORM_SDK_HOST_PORT:-18080}:8080` | PASS |
| 中台管理端口 | 仅回环 | `127.0.0.1:${PLATFORM_ADMIN_HOST_PORT:-18082}:8082` | PASS |
| 访客服务暴露面 | 不映射宿主机 | `agent` 仅 `expose: 8081`，无 `ports` | PASS |
| Caddy 启动条件 | 仅 `public` profile | `profiles: ["public"]`，`up` 分支启动参数为 `db platform agent`，不含 caddy | PASS |
| Caddy 反代目标 | 只到访客 Agent | `Caddyfile` 两个 `handle` 均为 `reverse_proxy agent:8081`；全文无 `platform`／`8082`／`5432`／`11434`／`ollama` | PASS |
| 管理台来源限制 | 必须显式配置 | `ADMIN_ORIGIN` 为 `${ADMIN_ORIGIN:?…}` 必填，`Boundary` 据此校验 Origin 与 `X-Matrix-UI` | PASS |
| 密钥不落构建上下文 | `.env`、dump、pem 排除 | `.dockerignore` 含 `**/.env`、`**/*.dump`、`**/*.pem`、`deploy/backups` | PASS |
| 备份文件权限 | 600，目录 700，可读性校验 | `backup.sh` 三处均具备，并 `pg_restore --list` 验证 | PASS |

## 3　MA 应用与密钥配置

| 检查项 | 实测 | 结论 |
|---|---|---|
| MA 应用身份 | `platform` 与 `agent` 均注入 `MA_PLATFORM_API_KEY`，来源同一 `.env` 变量 | PASS |
| 密钥分离 | `PLATFORM_API_KEY`（极光）与 `MA_PLATFORM_API_KEY`（MA）为两个独立必填变量，`.env.example` 分别注明「separate-random-ma-key」 | PASS |
| 私有模型密钥归属 | `PRIVATE_API_KEY`、`OLLAMA_URL`、`OLLAMA_PRIVATE_MODEL` 只在 `platform`，`agent` 容器拿不到 | PASS |
| 必填校验 | 上述密钥与 `ADMIN_ORIGIN`、`AGENT_PUBLIC_ORIGIN`、`DB_*` 均为 `${VAR:?…}`，缺失时 compose 直接失败而非降级 | PASS |
| 模板覆盖度 | compose 引用的变量除 `POSTGRES_DB`／`POSTGRES_USER`（db 服务内部派生）外，全部在 `.env.example` 有样例 | PASS |
| 占位值拦截 | `deploy.sh` 拒绝 `replace-with-` 前缀值与 `https://help.example.com` 占位 | PASS |
| 私有链路不回云 | 未发现把 `PRIVATE_API_KEY` 或 Ollama 地址下发给访客服务的路径 | PASS |

## 4　plan 第 4 节与部署文档对照

| plan 第 4 节要求 | 修改前 | 本轮处理 |
|---|---|---|
| 上线顺序：数据库扩展 → 中台双兼容 → 客服配置 → 两前端 | 手册只有「升级、回切」，无顺序 | 已写入「发布顺序（002 起）」五步，并说明 Compose 依赖已固化为 `db → platform → agent → caddy` |
| 先在隔离库做备份恢复演练 | 无 | 已写入第 1 步，作为进入线上升级的前置门 |
| MA 默认无绑定、旧入口固定极光 | 无 | 已写入第 3 步 |
| 回退先关闭 MA 入口和导入，再回退前端与客服 | 只有 `rollback` 命令说明 | 已写入「回退顺序（002 起）」第 1–2 步，含停 Caddy 的具体命令 |
| 保留支持授权复核的中台与新增表 | 只有「不会撤销 Flyway」 | 已写入第 3 步，并明确不得回退到忽略停用／解绑状态的检索逻辑 |
| 数据库不兼容时人工恢复、不自动覆盖 | 已有 | 保留，并补「复核 `search_path` 与 `matrix` schema」 |
| 管理端口不对公网、Linux 仅校验配置脚本 | 已有安全边界段 | 在发布顺序末尾重申一次 |

### `search_path = matrix, public` 部署约定（本轮补充）

WP-1 演练已证实：临时库缺少该约定时，Flyway 在空 `public` 上重建 V1–V3，存量 `matrix` 数据对应用不可见。核对到的依赖链如下：

| 环节 | 事实 | 位置 |
|---|---|---|
| 迁移脚本 | 表名不带 schema 前缀 | [V1__platform_schema.sql](../../../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/resources/db/migration/V1__platform_schema.sql) |
| 平台配置 | `spring.flyway.enabled: true`，未设 `schemas`／`default-schema` | [application.yml](../../../../../llm-matrix-platform/llm-matrix-platform-server/src/main/resources/application.yml#L30-L31) |
| Windows 本机 | `ALTER ROLE … IN DATABASE … SET search_path = matrix, public`，并 `CREATE SCHEMA matrix` | [provision.ps1](../../../../../scripts/provision.ps1#L41-L47) |
| Compose 部署 | **两者都没有** | [init-db.sh](../../../../../deploy/init-db.sh#L10-L17) |

已在部署手册「准备配置」下新增「数据库 schema 约定（必做）」小节，给出 `ALTER ROLE … SET search_path` 命令、失败表现与引用 P1-1。

## 5　发现的问题（只报告，未修改）

| 编号 | 级别 | 问题 | 证据 | 影响 | 建议 |
|---|---|---|---|---|---|
| P1-1 | 高 | Compose 首次初始化未创建 `matrix` schema，也未设置 `search_path` | `init-db.sh` 仅 `CREATE EXTENSION`、`CREATE ROLE`、`ALTER DATABASE … OWNER`；`application.yml` 未配 `flyway.schemas` | 新环境 Flyway 把默认 schema 解析为 `public`，所有表建在 `public`；从 `matrix` 备份恢复的库会被当成空库重建迁移，表现为「数据在但查不到」。已有数据卷升级前同样必须先核对 | 二选一：在 `init-db.sh` 补 `CREATE SCHEMA matrix AUTHORIZATION $DB_USER` 与 `ALTER ROLE $DB_USER IN DATABASE $POSTGRES_DB SET search_path = matrix, public`；或在平台配置 `spring.flyway.schemas`／`default-schema: matrix` 并保证 schema 存在。修订后用 WP-1 的恢复演练复验一次 |
| P2-1 | 中 | 默认 `up` 不启动 `ollama`，但默认 `OLLAMA_URL=http://ollama:11434` 指向它 | `compose.yaml` ollama `profiles: ["ollama"]`；`deploy.sh up` 只起 `db platform agent` | 按手册默认步骤首次上线后，入库向量化与私有模型调用会全部连接失败（fail closed，不会转云，故非安全问题），容易被误判为「平台故障」 | 在 `up` 结束提示中输出「未启用 ollama profile，需外接地址」的检查项，或在 `check` 中探测 `OLLAMA_URL` 可达性。手册已在发布顺序第 4 步点明 |
| P2-2 | 中 | 管理端口在容器内监听 `0.0.0.0` | `compose.yaml` `ADMIN_ADDRESS: 0.0.0.0`，`SERVER_ADDRESS: 0.0.0.0` | 宿主机侧已绑定回环、公网不可达，符合要求；但同一 Compose 网络内的 `agent`、`caddy` 容器可以直连 `platform:8082`，与「管理端只本机可达」的表述存在细节差距 | 记录该前提；如需收紧，可把 `agent`／`caddy`／`db` 分到不同网络，管理端口只挂内部网络，或对管理端增加来源校验。`0.0.0.0` 不能改成 `127.0.0.1`，否则宿主机端口转发失效 |
| P3-1 | 低 | `platform` 健康检查只探 SDK 端口 | `healthcheck` 仅 `http://127.0.0.1:8080/health` | 管理端（8082）异常时 Compose 仍报健康，`--wait` 无法发现 | 增加一条管理端口探测，或在使用管理台前按手册手工 `curl` |
| P3-2 | 低 | 边缘未设置安全响应头 | `Caddyfile` 仅 `encode` 与 `reverse_proxy` | 缺 HSTS 等头部，首屏安全基线略弱（`frame-ancestors` 由 Agent 自身下发，已核对） | 后续在 Caddy 站点块补 HSTS、`X-Content-Type-Options` 等 |
| P3-3 | 低 | `rollback` 覆盖 `:current` 标签 | `deploy.sh rollback` 把 `:previous` 重新打到 `:current` | 回退后新版本镜像若只以 `:current` 存在则失去引用；再次 `up` 会重建并覆盖 `:current`，回退不具黏性 | 发布时使用版本化 `IMAGE_TAG`（如日期或提交号），回退记录对应 tag |

已核对为**符合预期**、无需修改的几点：`up` 内顺序为备份 → 快照 → 构建 → 启动；`rollback` 使用 `--no-build` 且提示「数据库未回滚」；`backup.sh` 空文件与不可读文件会删除并失败退出；`logs` 默认 `--tail 200`；`status`／`logs` 均先校正 `.env` 权限。

## 6　本轮文档改动

只改 `deploy/README.md`：

1. 「准备配置」新增「数据库 schema 约定（必做）」小节（含命令、失败表现、与 WP-1 的对应）。
2. 原「升级、回切与数据库恢复」拆为「发布顺序（002 起）」与「回退顺序（002 起）」，逐条对齐 plan 第 4 节；原备份与回切细节保留。

未改：`compose.yaml`、`Caddyfile`、`deploy.sh`、`backup.sh`、`init-db.sh`、`.env.example`、`tasks.md`、`acceptance.md`、业务代码。

## 7　未覆盖与遗留

- 未在 Linux Docker 主机执行 `docker compose config`、镜像构建与健康检查，本记录只证明配置文本与脚本逻辑符合约定。
- 未验证 Caddy 证书签发、DNS 与防火墙；未验证 SSH 本地转发下的管理台实际访问。
- P1-1 修复后需重跑 WP-1 的隔离库恢复演练与一次全新库初始化，才能确认 `matrix` schema 路径在两个方向都成立。
- 本记录不改变 A7 结论：A7 仍为「未通过」，其中「Linux 仅校验配置脚本」一项因本次为静态核对，只记为部分覆盖。
- 脱敏自查：无连接串、口令、密钥、真实请求 ID 与绝对用户路径；脚本内出现的均为变量名与默认端口。
