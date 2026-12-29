# 工程目录与依赖边界

**MVP 工程布局**　工作空间根目录并列存放中台、客服和文档。两个 Java 服务分别构建、测试、部署。首版用一个工作空间管理，暂不引入 Git 子模块或跨服务父 POM。

## 1. 工作空间全貌

下图包含计划目录。四个工程与部署脚本已经落地。标注“后续”的内容等有真实需求时再建。

```text
LlmMatrixAgent/
├── README.md                            项目入口与当前范围
├── contracts/openapi/                   三份持续维护的接口契约
├── AGENTS.md                            AI 辅助开发约定
├── docs/                                跨工程文档，独立于 Java 源码
│   ├── README.md                        需求台账、演进记录与工作方式
│   ├── architecture/
│   │   ├── data-model.md                中台数据模型与事务约束
│   │   ├── overview.md                  全局架构基线
│   │   └── project-layout.md            本文，长期有效的工程边界
│   ├── development/getting-started.md   Windows 原生启动
│   └── specs/
│       ├── _template.md                 新需求模板
│       └── 001-jpush-support-mvp/
│           ├── spec.md                  用户场景、范围、验收与评测
│           ├── plan.md                  本期架构、接口与实施顺序
│           ├── tasks.md                 任务与依赖
│           ├── acceptance.md            验收执行记录
│           ├── assets/                  本期四层架构图 PNG / SVG
│           └── evidence/                保存脱敏证据
├── llm-matrix-platform/                 中台服务，独立 Maven 工程
├── llm-matrix-agent/                    Agent 后端，首个业务为极光推送客服
├── llm-matrix-agent-frontend/           访客问答页，独立构建
├── llm-matrix-platform-frontend/        首版知识管理台，独立构建
├── deploy/                              仅用于 Linux 云服务器部署
│   ├── compose.yaml                     中台、客服、PostgreSQL 与 pgvector
│   ├── .env.example                     变量名和占位值，不含 Key
│   └── README.md                        启动、外接 Ollama、健康检查、停机
├── evals/                               标注集与评测程序
└── tests/e2e/                           跨服务黑盒验收与模型替身
```

**放置原则**　单服务测试放各模块的 `src/test`。跨服务验收放根目录的 `tests/e2e`。单服务镜像定义随服务维护，组合启动和依赖准备放根目录的 `deploy`。所有跨服务需求都只有一个根目录下的 `docs/specs` 条目。

## 2. 两个 Java 工程

沿用 MA 的目录习惯。每个服务根 POM 负责聚合模块，父 POM 负责版本与插件。每个工程的 Maven 子模块共同产出一个可启动的 Spring Boot 服务。

```text
llm-matrix-platform/
├── pom.xml                              聚合 POM
├── component-api/
│   └── llm-matrix-platform-api/          请求上下文和通用错误定义
├── component-dep/
│   ├── llm-matrix-platform-parent/       JDK、Spring Boot、依赖和插件版本
│   ├── llm-matrix-platform-core/         知识、模型网关、权限与用量
│   ├── llm-matrix-platform-adminapi/     管理员上传、任务、片段、试检索及下架
│   └── llm-matrix-platform-sdkapi/       面向调用应用的 HTTP 接口
└── llm-matrix-platform-server/           PlatformApplication、配置与装配

llm-matrix-agent/
├── pom.xml                              聚合 POM
├── component-api/
│   └── llm-matrix-agent-api/           访客问答请求、响应、引用和状态
├── component-dep/
│   ├── llm-matrix-agent-parent/        JDK、Spring Boot、Spring AI 版本
│   ├── llm-matrix-agent-core/          会话、检索客户端、证据判断、生成和校验
│   └── llm-matrix-agent-portal/        面向访客的 HTTP 接口
└── llm-matrix-agent-server/              AgentApplication、配置和装配
```

每个子模块都有自己的 `pom.xml`。两个父模块使用公开依赖，其他模块通过相对路径继承本工程父 POM。根 POM 的模块聚合与 Java 代码依赖分开管理。

| 依赖方向 | 允许做什么 | 边界 |
|---|---|---|
| server → sdkapi、adminapi 或 portal → core → api | 启动装配、接收请求、执行业务、使用契约 | Controller 使用 DTO 时显式依赖本服务 api。api 不依赖 core、数据库或启动模块 |
| agent-core → 中台 HTTP 接口 | 调用检索 API 与 OpenAI 兼容聊天 API | 不引中台内部模块、数据访问对象或供应商凭据，不要求先在本机安装中台 JAR |
| platform-core 中的 knowledge → gateway | 通过 Java 接口请求向量，不发回环 HTTP | 网关不反向调用检索，知识服务不直连模型厂商 |
| platform-core 中的 gateway → provider / usage | 选择获准部署、计量、记录结果 | 不处理客服话术、会话或业务工具 |

`sdkapi` 是服务端暴露给调用方的 HTTP 入口。将来的 Java SDK 是独立客户端制品。MVP 的客服用 Spring AI 调兼容聊天接口，用普通 HTTP 客户端调检索接口。

## 3. 模块内如何放代码

使用独立包名前缀 `io.llmmatrix`，正式发布前确认命名空间。两个服务分别使用 `platform` 和 `agent`。下面只展示业务包，不额外拆成 Maven 模块。

```text
platform-core/src/main/java/io/llmmatrix/platform/
├── ingest/                              文档校验、切片、任务、事务发布、Mapper
├── retrieval/                           两路召回、融合与证据复核
└── model/                               Spring AI 适配、模型隔离、安全检查、调用计量

agent-core/src/main/java/io/llmmatrix/agent/core/
├── chat/                                会话问答入口
├── session/                             短期会话、绑定与清理
├── client/                              知识检索客户端、中台模型客户端
└── citation/                            证据检查、引用与链接组装
```

图中 `platform-core` 和 `agent-core` 是上节长模块名的简称。按业务域就近放置 service、entity、repository 或 mapper。Controller 只处理协议和参数，不直接操作数据库。持久化实体不作为对外响应。

| 资源 | 建议位置 |
|---|---|
| 表结构、向量扩展检查和迁移 | 中台 core 的 `src/main/resources/db/migration/` |
| 数据访问 SQL | 普通 CRUD 使用 MyBatis-Plus Mapper，向量写入与检索使用同一数据源上的 JdbcClient。见[数据库分工](../specs/001-jpush-support-mvp/plan.md#persistence) |
| 客服 Prompt 与模板版本 | 客服 core 的 `src/main/resources/prompts/` |
| 环境配置、启动类、健康检查 | 各自 server 模块。真实密钥由运行环境注入 |
| 首版问答页 | `llm-matrix-agent-frontend` 独立构建，页面只访问同源客服接口。开发时 Vite 代理，部署时可将静态产物打入 Agent 镜像 |

### 中台知识管理前端

```text
llm-matrix-platform-frontend/
├── src/
│   ├── api/             文档、任务和试检索
│   ├── views/           默认文档列表、分块详情、检索测试
│   ├── components/      上传弹窗、片段详情、任务状态
│   └── main.ts
├── package.json
└── vite.config.ts
```

开发时 Vite 代理至中台，部署时由中台同源提供静态页面。adminapi 和 sdkapi 复用中台 core，管理端仅本机访问并校验请求来源，应用端校验服务凭据。

### 访客问答前端

```text
llm-matrix-agent-frontend/
├── package.json
├── vite.config.ts
└── src/
    ├── api/                             客服问答接口和响应类型
    ├── components/                      消息、输入框、引用卡片
    ├── views/chat/                      单页问答与错误提示
    ├── App.vue
    └── main.ts
```

后台前端与访客前端分开规划。访客端首版一个页面，无内部 Agent 菜单、运营页面和多应用路由。

## 4. 参考 MA 后做出的取舍

已对照 MA 的 metadata、global、workflow 和 gateway 工程根目录及 Maven 聚合配置。它们按服务组织，普遍保留 component-api、component-dep 和独立 server，具体组件数量随职责变化。这里只采用组织方式，不复制企业代码、内部包名、私有父 POM 或环境配置。

- **保留** 父 POM 集中管理版本、API 契约与实现分离、按调用方拆控制器、server 独立启动。中台用 sdkapi 和 adminapi，客服先用 portal。
- **精简** 文档处理任务先在中台进程内执行。出现独立调度和扩容需求时再考虑 task。没有第二套后台、内部接口或稳定复用点时，不建 iportal、internal、common 空模块。
- **调整** 模型兼容接口保留原协议的响应和错误格式，不能加业务统一响应外壳。首版按 PostgreSQL 与 pgvector 设计，不复制 MA 的中间件组合。
- **演进** 出现第二个接入团队后评估独立 SDK。故障巡检另起同级工程，禁止放入客服 core。新增工程之前先登记需求和验收场景。

## 5. 开始实施后怎样检查边界

1. 两个 Java 工程各自独立构建，任何一个都不要求另一个服务的源码、父 POM 或本地安装包。问答页独立构建后能连接客服接口。
2. 只启动中台即可完成受控入库、授权检索和模型接口冒烟。客服可用中台替身独立进行测试。
3. 停掉客服，中台仍能检索。停掉中台，客服明确提示依赖不可用，不直连数据库、Ollama 或云端。

## Linux 部署目录（实施阶段创建）

本地用 Windows 原生 PostgreSQL、Ollama、IDEA 和 Vite，跳过此目录。

```text
deploy/
├── compose.yaml            两个应用、数据库、健康检查和持久卷
├── compose.cloud.yaml      云端模型、反向代理与端口限制
├── deploy.sh               首次部署与更新，支持 check、up、status、logs、rollback
├── backup.sh               数据库备份并检查备份可读性
├── Caddyfile               客服公网和管理端私有入口
├── .env.example            配置项示例，不含真实密钥
└── README.md               源码拉取、预检、部署、自检、备份、恢复和回滚
```

两个 Java 工程分别维护 Dockerfile。对应前端构建产物随镜像交付。详见[部署设计](../specs/001-jpush-support-mvp/plan.md#cloud)。
