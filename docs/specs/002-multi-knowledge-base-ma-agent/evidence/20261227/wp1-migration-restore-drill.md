# 002 · WP-1 存量迁移与恢复演练（2026-12-27，Windows 原生）

[任务](../tasks.md) · [验收](../acceptance.md) · [方案](../plan.md)

**结论**　V3 迁移、catalog 校验、迁移后恢复校验三项均通过。001 存量库、文档、版本、片段 ID 与 1024 维向量内容前后完全一致；重复启动为幂等；归档与恢复的状态流转符合数据模型约定。存在 3 项未覆盖范围（见"未覆盖与风险"）。

本记录为测试方独立演练，未修改业务代码、`tasks.md` 与 `acceptance.md`。演练使用的临时实例、临时库与迁移后 dump 已在结束时销毁；本文不含连接串、口令、服务密钥与真实请求 ID。

## 1　环境与边界

| 项 | 内容 |
|---|---|
| 数据库 | 本机 PostgreSQL 18.3 + pgvector，**新建一次性实例**（127.0.0.1:55432，演练结束即停止并删除数据目录） |
| 迁移工具 | 平台 JAR 内 Flyway（`llm-matrix-platform-server-0.1.0-SNAPSHOT.jar`，构建时间 2026-12-27 20:41:47） |
| 运行时 | JDK 21.0.11；应用临时端口 28080（服务）/28082（管理台），与在跑实例的 8080/8082 不冲突 |
| 数据来源 | `.local/pre002-20261227202750.dump`，172,154 字节，SHA-256 `9E081ACE…D600E8` |
| 未触碰对象 | 5432 上的现有开发库/测试库/生产库只读不写；本次未连接、未迁移、未 dump 这些库（演练前后 5432 监听状态一致） |
| 业务代码 | 未修改；校验脚本放在被忽略的 `.local/wp1-002/`，不入库 |

演练脚本：`.local/wp1-002/run-all.ps1`、`baseline.sql`、`after_checks.sql`、`digest.sql`、`catalog_check.py`；原始输出 `drill.out`、应用日志 `app-run1.out`、`app-run2.out` 均留在该忽略目录内。

## 2　执行命令（已脱敏）

```powershell
# 1) 一次性实例 + 恢复 V2 存量快照
initdb -D <临时数据目录> -U postgres --auth=scram-sha-256 --encoding=UTF8 --locale=C --pwfile=<临时口令文件> -N
pg_ctl -D <临时数据目录> -l <pg.log> -o "-p 55432 -h 127.0.0.1" -w start
createdb matrix_wp1
psql -d matrix_wp1 -c "CREATE EXTENSION IF NOT EXISTS vector"
pg_restore --no-owner --no-acl --exit-on-error -d matrix_wp1 <pre002 dump>
# 复刻 scripts/provision.ps1 的 schema 约定（本机角色按角色库级设置 search_path）
psql -d postgres -c "ALTER DATABASE matrix_wp1 SET search_path TO matrix, public"
psql -d matrix_wp1 -f baseline.sql      # 迁移前基线

# 2) 首次启动，由 Flyway 执行 V3
$env:DB_URL=<临时库 JDBC 地址>; $env:DB_USER=postgres; $env:DB_PASSWORD=<临时口令>
$env:SERVER_PORT=28080; $env:ADMIN_PORT=28082; $env:ADMIN_ORIGIN=http://127.0.0.1:28082
$env:PLATFORM_API_KEY=<随机 32 位>; $env:MA_PLATFORM_API_KEY=<随机 32 位>; $env:PRIVATE_API_KEY=<随机 32 位>
java -Xmx320m -Dmatrix.ingestion.poll-ms=3600000 -jar <server jar>
# 健康检查通过后执行 after_checks.sql，比对基线与迁移后数据

# 3) 二次启动，验证幂等
# 同一条启动命令，重启后再次取 digest.sql 摘要

# 4) catalog 行为校验（管理端口）
python -B .local/wp1-002/catalog_check.py

# 5) 迁移后恢复校验
pg_dump -d matrix_wp1 -n matrix -Fc -f migrated.dump
createdb matrix_wp1_check && psql -d matrix_wp1_check -c "CREATE EXTENSION IF NOT EXISTS vector"
pg_restore --no-owner --no-acl --exit-on-error -d matrix_wp1_check migrated.dump
# 两侧分别执行 digest.sql，逐行比对
```

入库轮询用 `-Dmatrix.ingestion.poll-ms=3600000` 显式拉长，避免恢复出的 16 条历史入库任务触发真实向量模型调用。

## 3　结果与耗时

| 阶段 | 结果 | 耗时 |
|---|---|---|
| 临时实例初始化 + 恢复 dump + 基线采集 | 通过，`pg_restore` 退出码 0，stderr 为空 | 9.06 s（其中 `pg_restore` 0.26 s） |
| 首次启动执行 V3 | 通过："Migrating schema \"matrix\" to version 3"，"Successfully applied 1 migration"，应用启动 7.52 s | 11.98 s（启动 + 校验 + 停止） |
| 二次启动 | 通过："Schema \"matrix\" is up to date. No migration necessary."，应用启动 7.69 s，摘要 0 差异 | 10.65 s（启动 + 摘要 + catalog + 停止） |
| catalog 校验（20 项 HTTP 检查） | 20/20 通过 | 2.81 s |
| 迁移后 dump → 恢复校验 | 通过，dump 179,945 字节，两侧摘要 0 差异 | 2.58 s |

Flyway 记录的执行时间：V3 约 0.116 s；历史表仅新增 1 行 V3，V1/V2 保持 `success=true` 原值。

## 4　001 存量数据保全（迁移前 → 迁移后）

| 指标 | 迁移前 | 迁移后 | 结论 |
|---|---|---|---|
| 文档数 / 其中生效 | 12 / 10 | 12 / 10 | 不变 |
| 文档 revision 合计 | 18 | 18 | 不变 |
| 文档 ID 摘要 | `9d24ab12…` | `9d24ab12…` | 一致 |
| 版本数 / 版本 ID 摘要 | 15 / `fbdf78b6…` | 15 / `fbdf78b6…` | 一致 |
| 片段数 / 片段 ID 摘要 | 20 / `28399780…` | 20 / `28399780…` | 一致 |
| 向量维度 min/max | 1024 / 1024 | 1024 / 1024 | 一致 |
| 向量内容摘要（逐片段 MD5 汇总） | `6bc2424c…` | `6bc2424c…` | 一致（向量未被改写） |
| 操作审计行数 | 38 | 38 | 不变（迁移本身不写审计） |
| 入库任务行数 | 16 | 16 | 不变 |

摘要相同即表示记录集合与内容一致，不只是计数相等。

## 5　V3 结构与回填校验

| 检查 | 结果 | 证据 |
|---|---|---|
| Flyway V3 仅一条且成功 | PASS | rows=1 |
| 全部迁移脚本成功 | PASS | 1:true,2:true,3:true |
| 存量库回填默认值 | PASS | bases=1；`jpush-public` 状态 ENABLED、revision 1，名称/说明非空且长度合规 |
| 预置应用 | PASS | `jpush-support`、`engagelab-ma` 各 1 条，enabled=true，revision 1 |
| 极光仅绑原库 | PASS | `jpush-support -> jpush-public` 唯一绑定 |
| MA 空授权 | PASS | `engagelab-ma` 绑定 0 行，effective 为空 |
| V3 结构对象 | PASS | `UNIQUE(tenant_key,id)`、`application_base_reverse_idx`、`operation_audit_log` 的 `base_id`/`application_id`/`details` 三列、`document_id` 可空、`num_nonnulls(...)=1` 检查约束 |
| 库级文档分布 | PASS | `jpush-public` 迁移后仍为 12 篇/10 篇生效 |

## 6　catalog 行为（管理台 HTTP，20/20）

按任务书要求核对"归档/恢复行为是否符合 acceptance"：

| 场景 | 期望 | 实测 |
|---|---|---|
| 缺可信 Origin + `X-Matrix-UI` 头写操作 | 403 | 403 |
| 创建库（code `ma-data`） | 200，ENABLED，revision 1 | 200，同 |
| 重复编码 / 非法编码 | 409 / 400 | 409 / 400 |
| 极光客服仍只见原库 | 绑定列表仅 `jpush-public` | 通过 |
| MA 初始无绑定 | baseIds 与 effective 均为空 | 通过 |
| 绑定后生效范围 | effective 含新库 | 通过 |
| 用旧 revision 重复提交绑定/编辑 | 409 | 409 / 409 |
| 停用后 | 绑定保留、effective 为空 | 通过 |
| 仍被绑定时归档 | 409（须先解绑） | 409 |
| 解绑后归档 | 200，ARCHIVED | 200，rev 3 |
| 归档直接改启用 | 409（须经停用） | 409 |
| 归档恢复到停用 | 200，仍为 DISABLED | 通过 |
| 过程中 `jpush-public` 文档数与极光绑定 | 不变 | 10 → 10，绑定不变 |

审计行数由 38 增至 49，新增 11 条正好对应创建、重复拒绝、绑定、过期绑定、停用、过期编辑、归档被拒、解绑、归档、归档→启用被拒、归档→停用恢复，与操作一一对应。

## 7　迁移后恢复校验

对迁移后的库做 `pg_dump -n matrix -Fc`，恢复到第二个空库后比对摘要：flyway（含 checksum）、文档、版本、片段与向量、库、应用、绑定、审计、入库任务共 9 组摘要 **0 差异**。说明迁移结果可被标准 dump/restore 完整往返，适合作为上线前隔离库备份恢复的依据。

## 8　失败原因与修正（试运行记录）

均为演练脚本或环境适配问题，不是产品缺陷，也未触发任何业务代码修改：

1. `pg_restore --schema=matrix` 过滤掉 `CREATE SCHEMA`，报 `schema "matrix" does not exist`；改为整库恢复（该 dump 只含 `matrix` schema）。
2. 改为"预先建 schema"后又与 dump 自带的 `CREATE SCHEMA` 冲突，报 `schema "matrix" already exists`；最终采用不预建、不加过滤的恢复方式。
3. 首次启动时 Flyway 在 `public` 空 schema 上重建了 V1–V3，未命中存量表。根因是临时库没有复刻 `scripts/provision.ps1` 中 `ALTER ROLE ... SET search_path = matrix, public` 的约定；补上库级 `search_path` 后 V3 正确作用于存量 `matrix`。**部署与迁移环境必须保留该 schema 约定**，否则会误判为空库并重建。
4. 健康检查脚本使用了 PowerShell 7 才有的 `-NoProxy` 参数，在 PowerShell 5.1 下每轮抛错，表现为 90 s 超时；改为普通 `Invoke-WebRequest` 并设置 `NO_PROXY`。属脚本缺陷。
5. 若干试运行因上一次临时数据目录残留导致 `initdb` 拒绝初始化，已清理后重跑。

## 9　未覆盖与风险

- **并发保存**：本次未做"双窗口同时保存"的并发压测；A1 的并发 409 结论仍以既有集成测试记录为准，本记录不重复声明。
- **在途入库中断**：为防误调模型已禁用轮询，因此"停用中断在途任务/恢复后手动重试"未验证。
- **检索与生成链路**：全程未调用任何模型，MA 多库联合检索、证据复核、越权召回未验证。
- **数据规模**：dump 来自测试库的 V2 快照（12 篇文档、20 个片段），不代表开发/生产库体量；真正发布前的隔离库演练应在更接近实际数据的副本上进行。
- **已知告警**：Flyway 提示 PostgreSQL 18.3 高于其声明支持上限（17），仅告警，迁移成功；如后续升级 Flyway 需复测。
- 演练未验证前端管理台交互与 001 客服回归，属 T02-02/T02-06 范围。

## 10　附：本次未修改的文件

`docs/specs/002-multi-knowledge-base-ma-agent/tasks.md`、`acceptance.md` 均未改动；业务代码、迁移 SQL、脚本 `scripts/verify-postgres.ps1` 亦未修改。
