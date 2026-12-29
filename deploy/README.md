# Linux 云端部署

这里提供源码构建的 Compose 部署方式。构建在 Linux Docker 主机上运行，使用 Node 24 构建两个 Vue 前端、Maven 与 JDK 21 构建各自的 Spring Boot 服务。前端 `dist` 会在 Maven 打包前复制到对应 server 的 `src/main/resources/static`。无需在服务器预先安装 Java、Maven 或 Node。

## 安全边界

- PostgreSQL 不映射到宿主机端口，只加入 Compose 私有网络。
- 中台 SDK 和管理端分别映射到 `127.0.0.1:18080` 与 `127.0.0.1:18082`。管理端只能从服务器本机或 SSH 本地转发访问。
- 访客服务容器端口 8081 不直接映射到宿主机。启用 `public` profile 后，Caddy 在 80/443 接收流量并只转发到访客服务。
- Ollama 不发布宿主机端口。若使用独立 Ollama，应填写容器可路由到的地址，不能把云主机容器里的 `localhost` 当作开发电脑。
- `.env`、数据库卷、Caddy 证书及备份均在源码之外或被 Docker 构建上下文排除。不要提交密钥或真实用户数据。

## 准备配置

在 Linux 主机安装 Docker Engine 和 Docker Compose v2，然后进入仓库根目录。复制配置模板并设置高熵随机值。文件权限会由脚本收紧为仅当前用户可读写。

```bash
cp deploy/.env.example deploy/.env
chmod 600 deploy/.env
```

至少替换 `DB_BOOTSTRAP_PASSWORD`、`DB_PASSWORD`、`PLATFORM_API_KEY`、`MA_PLATFORM_API_KEY` 和 `PRIVATE_API_KEY`。这些值必须相互独立，可用 `openssl rand -hex 32` 生成。PostgreSQL bootstrap 用户与应用迁移用户分开。`DB_USER` 必须与 `DB_BOOTSTRAP_USER` 不同，并拥有应用数据库以允许 Flyway 管理表结构。首次初始化由 bootstrap 用户安装 vector 扩展。设置 `ADMIN_ORIGIN` 为本地管理页的精确来源，包含协议和端口。公开部署时还要将 `AGENT_PUBLIC_ORIGIN` 设为访客站点精确 HTTPS 来源，例如 `https://support.example.com`，不带结尾斜线。`DEEPSEEK_API_KEY` 可以暂时留空，但公开云端生成能力将不可用。模型供应商 Key 只放在服务器 `.env`。

可选配置 `GENERAL_PLATFORM_API_KEY` 用于访客服务调用通用助手应用。管理台可为通用助手应用签发独立凭据，通过 `127.0.0.1:18082` 的 SSH 管理入口获取后写入服务器 `.env`。通用助手应用禁用时将此项留空。此凭据用于应用身份认证，不代表终端用户授权。

天气 MCP 默认使用 QWeather。生产部署可按 QWeather 提供的配置填写 `QWEATHER_API_HOST` 和 `QWEATHER_API_KEY`。Open-Meteo 的本机非商业配置仅适合开发或测试，不可用于生产部署。

### 数据库 schema 约定

应用表位于 `matrix` schema，迁移脚本使用不带 schema 前缀的表名，平台 `application.yml` 未显式配置 `spring.flyway.schemas`。因此应用角色需要 `search_path = matrix, public`，与 Windows 本机 `scripts/provision.ps1` 的约定一致。

`deploy/init-db.sh` 会在 PostgreSQL 官方镜像首次初始化空数据卷时创建 `matrix` schema，并为应用角色设置数据库级 `search_path`。这项修复只对 Compose volume 的首次初始化生效。PostgreSQL 已初始化的数据目录不会再次运行 `init-db.sh`，所以现有数据库或 volume 不会自动获得该设置。

升级已初始化的数据库或 volume 前，先人工备份，并在对应数据库执行以下命令，将应用角色和数据库名替换为实际值，然后再按部署脚本升级：

```sql
ALTER ROLE <app> IN DATABASE <db> SET search_path = matrix, public;
```

例如可通过 `psql -d <db>` 连接到对应数据库后执行上述 SQL。恢复备份时也应核对 `matrix` schema 和应用角色的 `search_path` 是否符合该约定。缺少该设置时 Flyway 可能在 `public` 中初始化或查找表，导致 `matrix` 中的存量数据对应用不可见（[WP-1 演练](../docs/specs/002-multi-knowledge-base-ma-agent/evidence/20261227/wp1-migration-restore-drill.md) 第 8 节第 3 条记录了相关情况）。

## 检查并启动

```bash
bash deploy/deploy.sh check
bash deploy/deploy.sh up
bash deploy/deploy.sh status
```

`up` 会先检查源码入口和 Compose 配置。如果已有数据库容器在运行，会先调用 `backup.sh` 创建升级前数据库备份，再保存上一版服务镜像、构建新镜像并启动服务。初始化或明确跳过备份时可设置 `SKIP_BACKUP=1`，例如 `SKIP_BACKUP=1 bash deploy/deploy.sh up`。跳过意味着本次升级没有自动数据库快照。

`compose.yaml` 的健康检查访问中台 `http://127.0.0.1:8080/health` 和访客服务 `http://127.0.0.1:8081/health`。Docker 镜像构建和服务启动需在真实 Linux 主机完成，Windows 开发机不是本部署的验收环境。

## 公开访客入口

仅当 DNS 的 `PUBLIC_DOMAIN` 已指向服务器且防火墙允许入站 TCP 80/443、UDP 443 时启用 Caddy。Caddy 自动申请和续期 TLS 证书。

```bash
bash deploy/deploy.sh up-public
```

`AGENT_TRUSTED_PROXY` 默认为空。Agent 会忽略代理转发的客户端 IP，访客频率限制因此按 Caddy 来源地址共享。只有在确认 Agent 实际看到的直接代理 IP 稳定且配置准确时才填写该变量，避免信任伪造的转发头。

不要将 8080、8082、5432 或 11434 加入公网安全组。尤其不要用反向代理将整段 `/api` 指向中台管理服务。Caddy 配置只把流量转发到访客 Agent。

## 本机管理台访问

管理端宿主机绑定为回环地址。开发者从自己的电脑建立 SSH 本地端口转发，之后在本机管理页使用 `ADMIN_ORIGIN` 指定的来源访问。

```bash
ssh -N -L 18082:127.0.0.1:18082 <登录用户>@<服务器地址>
```

中台 SDK 同样只允许本机使用，默认宿主端口为 18080。需要调整时可在 `.env` 修改 `PLATFORM_SDK_HOST_PORT` 或 `PLATFORM_ADMIN_HOST_PORT`，两者仍由 Compose 绑定到回环。

## 外接或启用本机 Ollama

默认 URL 是 `http://ollama:11434`，适用于同一 Compose 网络里的 Ollama。私有测试模型使用 `OLLAMA_PRIVATE_MODEL`，与 `DEEPSEEK_API_KEY` 的公开生成配置分开。故障时私有请求不得回退到云端。本仓库不会自动下载模型，以免在不清楚模型大小或授权的情况下消耗磁盘及流量。Compose 内的 Ollama 设置 `OLLAMA_NO_CLOUD=1`，私有测试模型应选本地模型别名。

```bash
docker compose -f deploy/compose.yaml --profile ollama up -d ollama
docker compose -f deploy/compose.yaml exec ollama ollama pull qwen3-embedding:0.6b
```

先核实目标模型及磁盘空间，再拉取私有对话模型。若接外部 Ollama，把 `.env` 的 `OLLAMA_URL` 改为容器网络可达的地址，并在网络侧限制其访问范围。不要公开 Ollama 端口。

## 查看状态与日志

```bash
bash deploy/deploy.sh status
bash deploy/deploy.sh logs
bash deploy/deploy.sh logs platform
bash deploy/deploy.sh logs agent
```

Compose 会等待数据库、中台 SDK 和访客 Agent 通过健康检查后再报告成功。可在服务器本机检查中台 SDK 健康接口。

```bash
curl --fail http://127.0.0.1:18080/health
```

访客接口在公开部署时可通过 `https://<PUBLIC_DOMAIN>/health` 检查。应用健康接口能响应不代表外部模型可用，模型与检索还需在管理台或服务侧进行实际验证。

## 发布顺序（002 起）

顺序固定为：**数据库扩展 → 中台双兼容 → 客服配置 → 两前端**。Compose 的 `depends_on` 与健康检查已把它固化为 `db → platform → agent → caddy`，不要绕过脚本单独先起容器。

1. **隔离库备份恢复演练**　在隔离库上用备份副本验证 `pg_restore` 与 Flyway 增量，确认 `search_path` 约定生效、旧文档 ID／版本／向量不变。演练不通过不得进入线上升级。
2. **数据库扩展**　`bash deploy/deploy.sh up` 会先 `backup.sh` 生成升级前快照，再由平台启动时执行 Flyway 增量。升级窗口内不要并发写入；`SKIP_BACKUP=1` 只用于首次初始化。
3. **中台双兼容**　先只有中台升级。旧极光入口行为不变，MA 应用默认无绑定（空授权直接返回无依据，不调用生成），新增表与授权复核逻辑先落地。
4. **客服配置**　设置 `MA_PLATFORM_API_KEY`、`AGENT_PUBLIC_ORIGIN`；启用公开入口时再加 `PUBLIC_DOMAIN` 并 `bash deploy/deploy.sh up-public`。私有链路依赖 `ollama` profile 或外部 `OLLAMA_URL`，默认 `up` 不启动 Ollama。
5. **两前端**　中台管理台（含多库管理、绑定、导入）先于访客 Agent 前端；管理台仍只经 SSH 本地转发访问 `127.0.0.1:18082`。

发布后按 [验收记录](../docs/specs/002-multi-knowledge-base-ma-agent/acceptance.md) 核对 A1–A7。Linux Compose 只做配置与脚本校验，Windows 原生端到端才是验收环境；管理端口不对公网。

## 回退顺序（002 起）

回退与发布相反，且**先停用入口，再回退代码，最后才考虑数据库**：

1. **关闭 MA 入口与导入**　在管理台停用 MA 应用、解除库绑定并停止新导入；公开部署先停 Caddy 入口（`docker compose -f deploy/compose.yaml --profile public stop caddy`），避免回退期间继续对外服务。已显示的历史回答无法撤回，这一步只阻止新的越权或错误召回。
2. **回退前端与客服**　`bash deploy/deploy.sh rollback` 用 `:previous` 镜像重建 `platform` 与 `agent`，只回退容器镜像。
3. **保留中台与新增表**　保留支持授权复核的中台版本与 V3 新增表（库、应用、绑定、审计），不回滚 Flyway，也不回到缺少停用状态过滤的检索逻辑——忽略停用／解绑状态的旧版本会直接造成越权召回，禁止使用。
4. **数据库只在明确目标下恢复**　出现不可兼容迁移时先停止写入，评估变更，再从独立备份恢复到已确认的目标库，并复核 `search_path` 与 `matrix` schema 是否与备份一致。脚本不会自动覆盖数据库。

每次 `up` 在重建前把正在运行的服务镜像保存为 `llm-matrix-platform:previous` 和 `llm-matrix-agent:previous`。启动与回切都会等待健康检查，超时可通过 `DEPLOY_HEALTH_TIMEOUT` 调整，单位为秒。

```bash
bash deploy/deploy.sh rollback
```

回切只还原容器镜像，不会撤销 Flyway 数据库迁移。若新版本已执行不可兼容迁移，先停止写入，评估数据库变更，再从单独备份恢复到明确目标。脚本不会自动覆盖数据库。

手工生成数据库备份的命令如下。

```bash
bash deploy/backup.sh
```

备份以 PostgreSQL custom 格式保存在 `deploy/backups/`，文件权限为 600，目录权限为 700。脚本会用 `pg_restore --list` 检查文件可读性。应将备份安全复制到独立存储并定期演练恢复。恢复需要维护窗口、停止应用写入、确认目标数据库和人工执行 `pg_restore`。不要把备份直接导入正在服务的数据库。

## 停止服务

```bash
docker compose -f deploy/compose.yaml down
```

该命令停止并移除容器，但保留 PostgreSQL、模型与 Caddy 数据卷。需要删除卷会永久销毁数据库与卷中模型数据，本手册不提供自动删除操作。

## 部署顺序与数据库注意事项

仓库已包含部署所需的前端 lockfiles 和 Maven 工程。首次部署时，先按本手册准备 `.env`，再运行 `bash deploy/deploy.sh check` 检查源码入口与 Compose 配置，最后运行 `bash deploy/deploy.sh up` 构建并启动服务。公开访客入口需在 DNS、防火墙和 `PUBLIC_DOMAIN` 配置就绪后再运行 `bash deploy/deploy.sh up-public`。

Compose volume 首次初始化空 PostgreSQL 数据目录时，`deploy/init-db.sh` 创建 `matrix` schema 并为应用角色配置 `search_path = matrix, public`。该初始化脚本不会在已经初始化的数据库或 volume 上重跑。升级现有数据库或恢复备份前，应先人工备份，并在对应数据库执行 `ALTER ROLE <app> IN DATABASE <db> SET search_path = matrix, public;`，之后再按部署脚本升级。数据库细节见上面的 schema 约定。
