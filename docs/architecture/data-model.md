# 中台数据模型 · 001

当前实际表关系可在 [开发者中心](http://127.0.0.1:5173/#/developer) 的「数据模型 → 关系图」查看。[关系图和记录跳转说明](../specs/013-data-relationships/spec.md)

后续增量见 [002 多知识库](../specs/002-multi-knowledge-base-ma-agent/data-model.md) 和 [004 MA 服务端会话](../specs/004-harness-session/data-model.md)。入库阶段历史与记忆前后快照见 [010 开发者中心数据增量](../specs/010-developer-center/data-model.md)。应用凭证增量见 [012 应用凭证数据](../specs/012-dynamic-application-access/data-model.md)。以下保留 001 的原始设计范围。

[接口契约](../../contracts/README.md) · [发布流程](../specs/001-jpush-support-mvp/plan.md#persistence)

仅中台持久化。单部署、一个预置公开库。管理入口不建用户、会话、审批表。客服会话在 Agent 进程内。本文描述目标结构，实施时以中台 Flyway 增量迁移为准。

**[打开交互式表结构图](data-model.html)**　可搜索字段、查看类型和外键归属。下方是完整字段字典，实施前以本文为准。

## 1. 表关系与关键字段

实线关系表示归属。文档的 active_version_id 反向指向它自己的某个版本，用于选择当前可见内容。

```mermaid
erDiagram
    knowledge_base ||--o{ knowledge_document : contains
    knowledge_document ||--o{ knowledge_document_version : versions
    knowledge_document_version ||--o{ knowledge_chunk : chunks
    knowledge_document_version ||--o{ knowledge_ingestion_job : attempts
    knowledge_ingestion_job o|--o{ model_call_log : calls
    knowledge_document ||--o{ operation_audit_log : changes
    knowledge_document |o..o| knowledge_document_version : selects_active
    knowledge_document_version o|--o{ operation_audit_log : references
    knowledge_base {
        uuid id PK
        text code
    }
    knowledge_document {
        uuid id PK
        uuid base_id FK
        bigint revision
        uuid active_version_id FK
    }
    knowledge_document_version {
        uuid id PK
        uuid document_id FK
        integer version_no
    }
    knowledge_chunk {
        uuid id PK
        uuid version_id FK
        integer ordinal
        vector embedding
    }
    knowledge_ingestion_job {
        uuid id PK
        uuid version_id FK
        integer attempt
        text status
    }
    model_call_log {
        uuid id PK
        text trace_id
        uuid job_id FK
        text status
    }
    operation_audit_log {
        uuid id PK
        uuid document_id FK
        uuid version_id FK
        text action
    }
```

| 表名 | 用途 | 字段数 |
|---|---|---:|
| [knowledge_base](#knowledge_base) | 知识库 | 6 |
| [knowledge_document](#knowledge_document) | 逻辑文档 | 9 |
| [knowledge_document_version](#knowledge_document_version) | 文档版本 | 8 |
| [knowledge_chunk](#knowledge_chunk) | 知识片段 | 10 |
| [knowledge_ingestion_job](#knowledge_ingestion_job) | 入库任务 | 8 |
| [model_call_log](#model_call_log) | 模型调用 | 12 |
| [operation_audit_log](#operation_audit_log) | 操作审计 | 8 |

### 示例 · 新版本处理失败时，客服查到哪一版？

| 阶段 | revision | active_version_id | 最新任务 | 客服可查 |
|---|---:|---|---|---|
| 首次导入成功 | 1 | V1 | V1 / 1 成功 | V1 |
| 更新中断 | 2 | V1 | V2 / 1 失败 | V1 |
| 重试完成 | 2 | V2 | V2 / 2 成功 | V2 |
| 下架 | 3 | NULL | V2 / 2 成功 | 无 |

V1、V2 代指版本 UUID。列表的 latestJob 取最新版本的最大 attempt。生效原文、分块和引用按 active_version_id 取值，不能用最大 version_no 代替。

## 2. PostgreSQL 字段字典

共 61 个字段。PK 为主键，FK 为外键。默认值“—”表示写入方显式提供。时间为带时区时间戳。外键限制级联删除。所有业务标识对调用方均为不透明字符串。

<a id="knowledge_base"></a>

### 2.1 知识库 · `knowledge_base`

一个预置库，限定检索范围。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `tenant_key` | `text` | 否 | — | — | 企业部署标识，服务端配置 |
| `code` | `text` | 否 | — | — | 库编码，如 jpush-public |
| `visibility` | `text` | 否 | `PUBLIC` | — | 可见范围，首版仅 PUBLIC |
| `embedding_profile` | `jsonb` | 否 | — | — | 当前向量空间，含模型摘要、维度和预处理版本 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　UNIQUE (tenant_key, code)。同一库的查询向量与生效片段必须采用相同向量空间。

<a id="knowledge_document"></a>

### 2.2 逻辑文档 · `knowledge_document`

同一来源和适用范围只占一行，指向当前可检索的版本。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `base_id` | `uuid` | 否 | — | FK → [知识库](#knowledge_base) | 所属知识库 |
| `canonical_url` | `text` | 否 | — | — | 规范化原文地址 |
| `platform` | `text` | 否 | `ALL` | — | 适用平台，缺省归一化为 ALL |
| `applies_to` | `text` | 否 | `ALL` | — | 适用的产品或 SDK 版本 |
| `revision` | `bigint` | 否 | `1` | — | 并发控制序号，更新目标和下架均推进 |
| `active_version_id` | `uuid` | 是 | NULL | FK → [文档版本](#knowledge_document_version) | 当前生效版本，首次发布前或下架后为空 |
| `offline_at` | `timestamptz` | 是 | NULL | — | 最近一次仍有效的下架时间 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　UNIQUE (base_id, canonical_url, platform, applies_to)。CHECK (offline_at IS NULL OR active_version_id IS NULL)。复合外键 (id, active_version_id) 指向版本 (document_id, id)，建完两表后追加。

<a id="knowledge_document_version"></a>

### 2.3 文档版本 · `knowledge_document_version`

一次独立的内容快照，重试不增加版本号。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `document_id` | `uuid` | 否 | — | FK → [逻辑文档](#knowledge_document) | 所属逻辑文档 |
| `version_no` | `integer` | 否 | — | — | 文档内递增版本号，从 1 开始 |
| `title` | `varchar(255)` | 否 | — | — | 上传标题，随版本保存 |
| `raw_content` | `text` | 否 | — | — | 通过校验的 Markdown 原文 |
| `fingerprint` | `text` | 否 | — | — | 规范化输入和处理配置的内容指纹 |
| `profile` | `jsonb` | 否 | — | — | 切片参数、解析器版本和向量空间快照 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　UNIQUE (document_id, version_no) 和 UNIQUE (document_id, id)。version_no > 0。指纹不做全局唯一，允许恢复旧内容。

<a id="knowledge_chunk"></a>

### 2.4 知识片段 · `knowledge_chunk`

一行对应一个可召回片段，分别保留原文与模型输入。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `version_id` | `uuid` | 否 | — | FK → [文档版本](#knowledge_document_version) | 所属文档版本 |
| `ordinal` | `integer` | 否 | — | — | 版本内顺序，从 0 开始 |
| `title_path` | `text` | 否 | — | — | 章节目次，如 推送 API > audience |
| `source_span` | `jsonb` | 否 | — | — | 原文行号范围，startLine 与 endLine 从 1 起，含端点 |
| `content` | `text` | 否 | — | — | 展示和引用的片段正文 |
| `embedding_text` | `text` | 否 | — | — | 补充标题等上下文后的向量化输入 |
| `identifiers` | `text[]` | 否 | `{}` | — | 去重的技术标识符，含完整字段路径和末段，如 registration_id |
| `embedding` | `vector(n)` | 否 | — | — | pgvector 向量，n 在建表前实测锁定 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　UNIQUE (version_id, ordinal)，ordinal ≥ 0。identifiers 建 GIN 用于数组重叠匹配。向量先用精确余弦距离，模型维度变化时迁移并重建。

<a id="knowledge_ingestion_job"></a>

### 2.5 入库任务 · `knowledge_ingestion_job`

一次处理尝试对应一行，失败重试追加记录。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `version_id` | `uuid` | 否 | — | FK → [文档版本](#knowledge_document_version) | 目标版本 |
| `attempt` | `integer` | 否 | `1` | — | 尝试序号，重试递增 |
| `expected_revision` | `bigint` | 否 | — | — | 领取目标的文档修订号，发布时复核 |
| `status` | `text` | 否 | `PENDING` | — | 当前处理阶段，取值见下方状态机 |
| `error_code` | `text` | 是 | NULL | — | 失败时的脱敏错误码 |
| `updated_at` | `timestamptz` | 否 | `now()` | — | 每次状态迁移同步更新 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　UNIQUE (version_id, attempt)，attempt > 0。对非终态任务建 version_id 部分唯一索引。按 (status, created_at, id) 领取。

<a id="model_call_log"></a>

### 2.6 模型调用 · `model_call_log`

一次实际模型请求一行，在线请求可无入库任务。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `trace_id` | `text` | 否 | — | — | 跨服务关联号 |
| `request_id` | `text` | 否 | — | — | 当前请求号 |
| `job_id` | `uuid` | 是 | NULL | FK → [入库任务](#knowledge_ingestion_job) | 入库批次所属任务，问答和试检索为空 |
| `app` | `text` | 否 | — | — | 应用或内部执行方标识 |
| `purpose` | `text` | 否 | — | — | 建库、问题向量化、公开生成或私有测试 |
| `model` | `text` | 否 | — | — | 实际模型标识及可用版本 |
| `status` | `text` | 否 | — | — | SUCCESS、FAILED 或 TIMEOUT |
| `latency_ms` | `bigint` | 否 | — | — | 调用耗时，单位毫秒 |
| `input_tokens` | `integer` | 是 | NULL | — | 输入用量，未上报为空 |
| `output_tokens` | `integer` | 是 | NULL | — | 输出用量，未上报或不适用为空 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　索引 (trace_id, created_at)、(job_id)、(created_at)。耗时与已知用量非负。禁止保存完整消息、密钥和模型原始响应。

<a id="operation_audit_log"></a>

### 2.7 操作审计 · `operation_audit_log`

记录已定位到文档的操作，入口标识不代表个人身份。

| 字段 | PostgreSQL 类型 | 可空 | 默认值 | 键或引用表 | 含义 |
|---|---|---|---|---|---|
| `id` | `uuid` | 否 | — | PK | 本表主键，应用生成 |
| `document_id` | `uuid` | 否 | — | FK → [逻辑文档](#knowledge_document) | 操作对象 |
| `version_id` | `uuid` | 是 | NULL | FK → [文档版本](#knowledge_document_version) | 具体版本，文档级操作可为空 |
| `request_id` | `text` | 否 | — | — | 操作请求号 |
| `action` | `text` | 否 | — | — | 导入、重试、自动发布、下架或重新导入 |
| `entrypoint` | `text` | 否 | — | — | 本机管理端或后台任务 |
| `result` | `text` | 否 | — | — | 成功、失败或拒绝 |
| `created_at` | `timestamptz` | 否 | `now()` | — | 记录创建时间 |

**约束与索引**　索引 (document_id, created_at)、(created_at)。复合外键 (document_id, version_id) 指向版本 (document_id, id)。建档前拒绝的请求仅记脱敏安全日志。

## 3. 更新和恢复

来源去掉片段、规范主机及默认端口，保留路径与业务查询参数。版本的来源和适用范围由不可变逻辑键提供。

1. 逻辑键冲突时复用文档行并加行锁。指纹覆盖原文、标题、来源、平台、适用范围和处理配置。只和当前目标比对，相同返回已有任务，失败用重试。新目标递增 revision，创建不可变版本和首个任务。下架后普通上传返回 409，显式重新导入创建新目标。
2. 任务依次 PENDING → PARSING → EMBEDDING → PUBLISHING → SUCCEEDED。异常转 FAILED，过期转 SUPERSEDED。重试仅对当前目标的最后一次失败创建下一次尝试，重复请求返回已有后继任务。进程重启后把中断的运行中任务置失败，未领取任务保留。
3. 远程向量化在事务外。发布前锁文档，复核 revision、目标和任务状态，短事务写块、切指针、标成功并记审计。失败整笔回滚，另起事务记失败。下架同样锁行，推进 revision、清空指针、设置 offline_at，重复下架幂等。重新导入成功才清除下架标记。
4. 可见性由生效指针决定。文档可处于未生效、生效、下架，版本是否当前由指针推导，处理进度来自任务。旧版生效与新版失败可同时显示。两路检索和引用复核共用相同授权谓词，先过滤后排序。
5. 首版保留历史版本与失败记录，按磁盘占用复核，暂不自动清除。诊断及审计建议保留 30 天，到期按维护手册清理。仅导入可留存资料。


[002 V3 增量字段与约束（T02-01 已实现，以上保留 001 基线）](../specs/002-multi-knowledge-base-ma-agent/data-model.md)

## 014 通用 Agent 数据增量 · V7

014 通过 Flyway `V7__general_agent.sql` 增加工具目录、MCP Server、应用工具授权、工具执行记录和附件表。应用凭证字段沿用 [012 应用凭证数据](../specs/012-dynamic-application-access/data-model.md)。迁移初始化 `local/general-assistant` 及天气、搜索、网页读取工具。

| 表 | 中文名称 | 主要字段与含义 |
|---|---|---|
| `mcp_server` | MCP 服务配置表 | `code` 服务编码（主键）；`endpoint` Streamable HTTP 地址（唯一）；`enabled` 服务启用状态。 |
| `agent_tool` | Agent 工具注册表 | `name` 平台工具名（主键）；`server_code` MCP 服务归属，可空表示平台内置 HTTP 工具；`remote_name` MCP 远端工具名；`description` 描述；`input_schema` JSON 参数 Schema；`enabled` 工具启用状态。 |
| `application_tool` | 应用工具授权表 | `application_id` 应用外键；`tool_name` 工具外键；联合主键表示应用授权某工具。授权应用不替代用户级授权。 |
| `harness_tool_execution` | Harness 工具执行记录表 | `id` 执行记录标识；`run_id` 运行实例外键；`tool_name` 工具名；`call_id` 模型调用标识；`status` 执行状态；`latency_ms` 耗时；`created_at` 创建时间。参数正文不在此表保存。 |
| `harness_attachment` | Harness 会话附件表 | `id` 附件标识；`owner_key` 会话所有者；`thread_id` 会话线程外键；`mime` MIME 类型；`data` 图片二进制，约束最大 2 MiB；`created_at` 创建时间。读取按附件、owner 和 thread 三者匹配。 |

MCP 工具发现会更新 `agent_tool` 的远端描述和 Schema，并保留不兼容变更时的禁用状态。执行时再次按当前应用、应用启用状态、工具启用状态、MCP 服务状态和授权关系筛选。工具参数只记录调用状态及耗时，避免把可能敏感的内容写入执行日志。

专项验收中，开发者中心对上述五张新增表的预览请求均返回 HTTP 200，结果未输出 `data` 或 `endpoint` 字段。该证据只说明当前预览响应已脱敏，不表示附件内容或其他敏感字段已通过全面安全审计。

## 016 Runtime 诊断增量 · V8 已实施

V8 为已有运行和调用表增补关联及脱敏诊断元数据，不创建新的业务数据表。

| 表 | 新字段 | 中文含义及约束 |
|---|---|---|
| `harness_run` | `runtime` | 本轮执行 Runtime，例如 Java 或 dsh。 |
| `harness_run` | `termination` | 白名单终止原因；仅记录实际状态或已知失败类别，不拼入异常正文。 |
| `model_call_log` | `run_id` | 可空的执行实例外键，引用 `harness_run.run_id`，删除运行记录时 `ON DELETE SET NULL`。 |
| `model_call_log` | `round_no` | 本轮模型调用序号，用于恢复调用顺序。 |
| `model_call_log` | `diagnostic` | 脱敏模型诊断 JSON，只允许角色、上下文计数变化等白名单元数据。 |
| `harness_tool_execution` | `round_no` | 工具调用所在的模型轮次。 |
| `harness_tool_execution` | `diagnostic` | 脱敏工具诊断 JSON，只允许参数结构摘要、结果摘要及 MCP 通信阶段等元数据，不存参数原始值或完整结果。 |

关联图为 `trace_id → harness_run → model_call_log.run_id / harness_tool_execution.run_id`。`round_no` 将模型调用和工具执行按轮次配对。写入与管理读取分别采用字段白名单。Runtime 在历史 payload 缺失时由管理 API 投影为 `UNRECORDED`，数据库 NULL 不做回填。`diagnostic` 不得携带提示词、推理、返回正文、图片或密钥。旧行没有诊断字段时显示未记录，不回填推算值。
