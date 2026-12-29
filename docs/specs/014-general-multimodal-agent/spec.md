# 014 · 通用多模态 Agent 最终架构方案

本次只做一个通用 Agent，统一支持**日常对话、天气查询、翻译、联网搜索总结、多模态交互和语音输入输出**。

基于现有项目扩展，重点掌握 Agent Loop、Tool Calling、MCP、Harness 和多模态的工程实现，控制服务数量和技术复杂度。

## 一、本次功能范围

| 功能 | 实现方案 |
|---|---|
| 普通对话 | DeepSeek 云端模型 |
| 多轮会话 | 复用已有 Harness 会话管理 |
| 文本翻译 | DeepSeek 原生能力 |
| 图片理解、截图翻译 | DeepSeek Vision |
| 语音输入 | ASR 语音转文字 |
| 语音输出 | TTS 文字转语音 |
| 天气查询 | 自研 Weather MCP Server |
| 联网搜索 | DeepSeek Search API |
| 网页阅读 | DeepSeek Fetch API |
| 多来源总结 | Agent Loop + 来源引用 |
| 工具自主选择 | Function Calling |
| MCP 扩展 | 统一 MCP Client Manager |
| 实时执行过程 | SSE |
| 执行链路可视化 | 扩展现有开发者中心 |

不接入知识库、不调用 Ollama、不进行 Embedding、不涉及邮件发送及多 Agent 协作。

---

## 二、最终总体架构图

采用 **Java 主体架构 + 可插拔 Harness Runtime + 统一工具管理 + MCP 扩展机制**。

```mermaid
flowchart TB

    subgraph L1["第一层　用户交互层"]
        direction LR
        WEB["Agent 聊天前端<br/>文字 · 图片 · 语音 · SSE"]
        ADMIN["中台管理前端<br/>应用 · 工具 · MCP · 执行链路"]
    end

    subgraph L2["第二层　Agent 应用层"]
        direction TB

        ENTRY["Agent Application Service<br/>应用路由 · 会话管理 · 流式响应"]

        subgraph AGENTS["智能体"]
            direction LR
            RAG["已有知识库助手<br/>极光推送 / EngageLab MA"]
            GENERAL["通用多模态助手"]
        end

        subgraph HARNESS["Agent Harness Runtime"]
            direction LR
            CONTEXT["Context<br/>上下文管理"]
            LOOP["Agent Loop<br/>模型决策与执行循环"]
            EXEC["Tool Dispatcher<br/>工具调度"]
            EVENT["Event<br/>执行事件"]
        end

        ENTRY --> RAG
        ENTRY --> GENERAL
        GENERAL --> LOOP
        CONTEXT --- LOOP
        LOOP --- EXEC
        LOOP --- EVENT
    end

    subgraph L3["第三层　Java AI 能力中台"]
        direction TB

        API["统一能力 API<br/>应用鉴权 · 权限控制 · 调用审计"]

        subgraph CAP["公共能力模块"]
            direction LR
            MODEL["模型服务<br/>文本 · 视觉"]
            VOICE["语音服务<br/>ASR · TTS"]
            TOOL["工具服务<br/>Tool Registry"]
            STATE["数据服务<br/>会话 · 附件 · 日志"]
        end

        HTTP["HTTP Tool Adapter"]
        MCP["MCP Client Manager"]

        API --> MODEL
        API --> VOICE
        API --> TOOL
        API --> STATE

        TOOL --> HTTP
        TOOL --> MCP
    end

    subgraph L4["第四层　外部模型、工具与数据资源"]
        direction LR
        DS["DeepSeek Flash"]
        SPEECH["云端语音 API"]
        SEARCH["DeepSeek<br/>Search / Fetch"]
        WEATHER["Weather MCP Server"]
        OTHER["其他 MCP Server<br/>后续扩展"]
        DB[("PostgreSQL")]
    end

    WEB --> ENTRY
    ADMIN --> API

    LOOP --> API
    EXEC --> API
    ENTRY --> API

    MODEL --> DS
    VOICE --> SPEECH
    HTTP --> SEARCH
    MCP --> WEATHER
    MCP -.-> OTHER
    STATE --> DB

    style GENERAL fill:#dcfce7,stroke:#16a34a,stroke-width:2px
    style HARNESS fill:#eff6ff,stroke:#2563eb,stroke-width:2px
    style TOOL fill:#ffedd5,stroke:#ea580c
    style MCP fill:#f3e8ff,stroke:#9333ea,stroke-width:2px
    style WEATHER fill:#f3e8ff,stroke:#9333ea
```

原有知识库助手继续沿用既有检索与生成链路，图中省略其内部细节。

---

## 三、整体需要多少个服务？

本次优先采用 **Java 实现轻量 Harness，参考官方 DeepSeek Harness 的插件化架构，保留官方 Runtime 接入接口**。

原因是当前已有 Java Harness 会话管理体系，重新引入一套 Node.js 运行时会增加状态同步、跨进程通信和部署成本。对于本次三个核心业务场景，Java Agent Loop 已经能够满足需求。

| 服务 | 技术栈 | 端口 | 状态 |
|---|---|---|---|
| `llm-matrix-agent-frontend` | Vue3 + TypeScript | 5174 | 扩展 |
| `llm-matrix-platform-frontend` | Vue3 + TypeScript | 5173 | 扩展 |
| `llm-matrix-agent` | Java 21 + Spring Boot | 8081 | 扩展 |
| `llm-matrix-platform` | Java 21 + Spring AI | 8080 / 8082 | 扩展 |
| `llm-matrix-mcp-server` | Java 21 + Spring AI MCP | 8091 | **新增** |
| PostgreSQL | PostgreSQL + pgvector | 沿用现有 | 复用 |

**本次仅新增一个 Java MCP Server，共两个前端、三个后端、一个数据库。**

不新增 Redis、消息队列、Python 服务、Node.js 后端运行服务或独立模型网关。

所有服务支持 Windows 原生命令行启动，后续支持 Linux Docker Compose 部署。

如果希望实际运行官方 DeepSeek Harness，可以后续新增独立的 `DeepSeekHarnessRuntime` 实现进行对照验证。本次方案不宣称已经使用官方 dsh 框架。

---

## 四、Agent Harness 核心架构

这是本次最值得投入的模块。

```mermaid
flowchart TB

    A["用户输入<br/>文字 · 图片 · 语音"] --> B["构建会话上下文"]

    B --> C["加载应用授权工具"]
    C --> D["DeepSeek 模型决策"]

    D --> E{"需要调用工具？"}

    E -->|否| F["生成最终回答"]

    E -->|是| G["工具参数与权限校验"]

    G --> H["执行工具"]

    H --> I["获取工具结果"]

    I --> J["追加到模型上下文"]

    J --> K{"超过执行限制？"}

    K -->|否| D
    K -->|是| L["受控停止"]

    F --> M["SSE 输出与会话保存"]

    M --> N["可选 TTS 语音播放"]

    style D fill:#dbeafe,stroke:#2563eb
    style H fill:#ffedd5,stroke:#ea580c
    style J fill:#f3e8ff,stroke:#9333ea
    style M fill:#dcfce7,stroke:#16a34a
```

### 核心 Java 模块

| 模块 | 职责 |
|---|---|
| `AgentRuntime` | 统一智能体执行接口 |
| `GeneralAgentRuntime` | 通用助手运行时 |
| `AgentLoop` | 驱动模型与工具循环交互 |
| `ContextBuilder` | 组织历史消息、图片、工具结果 |
| `ToolDispatcher` | 根据模型返回结果调度工具 |
| `ExecutionPolicy` | 最大执行次数、超时、权限限制 |
| `AgentEventPublisher` | 推送 SSE 执行事件 |
| `HarnessGateway` | 复用现有会话及执行记录 |

Spring AI 负责模型接入与工具协议抽象，应用掌握 Agent Loop 的执行控制权。

---

## 五、MCP 与工具扩展架构

工具管理统一归属 AI 中台，各 Agent 按应用权限获取可用工具。

```mermaid
flowchart TB

    A["通用 Agent"] --> B["Tool Registry<br/>统一工具目录"]

    B --> C["Tool Policy<br/>授权 · 校验 · 超时 · 审计"]

    C --> D["Tool Executor"]

    D --> E["HTTP Tool Adapter"]
    D --> F["MCP Client Manager"]

    E --> G["web_search<br/>联网搜索"]
    E --> H["web_fetch<br/>网页阅读"]

    F --> I["基础 MCP Server"]
    F -.-> J["GitLab MCP"]
    F -.-> K["Sentry MCP"]
    F -.-> L["其他 MCP"]

    I --> M["get_weather<br/>天气查询"]

    M --> N["和风天气 API"]

    style B fill:#dbeafe,stroke:#2563eb
    style F fill:#f3e8ff,stroke:#9333ea
    style I fill:#dcfce7,stroke:#16a34a
```

### 第一版注册三个工具

| 工具名称 | 类型 | 功能 |
|---|---|---|
| `get_weather` | MCP | 实时天气和未来天气预报 |
| `web_search` | HTTP | 搜索互联网公开资料 |
| `web_fetch` | HTTP | 读取网页原文 |

翻译、图片理解直接使用模型原生能力。

### 后续 MCP 扩展

中台提供 MCP Server 管理页面，支持：

- 添加、编辑、禁用 MCP Server。
- Streamable HTTP 协议。
- 连接测试。
- `initialize` 协议协商。
- `tools/list` 自动发现工具。
- `tools/call` 执行工具。
- 工具启用与应用授权。
- 工具执行日志。
- 多 Server 同名工具隔离。

后续接入兼容的 MCP Server，在传输方式、认证和工具协议均受支持的情况下，通过管理台配置完成，无需修改中台业务代码或重新部署。

---

## 六、多模态与语音架构

采用级联式语音交互，复用同一套 Agent Loop。

```mermaid
flowchart LR

    subgraph INPUT["多模态输入"]
        direction TB
        A["文字"]
        B["图片"]
        C["麦克风"]
    end

    C --> D["ASR<br/>语音转文字"]
    B --> E["图片附件服务"]

    A --> F["Agent Harness"]
    D --> F
    E --> F

    F <--> G["DeepSeek<br/>多模态理解"]
    F <--> H["天气 / 联网工具"]

    F --> I["文字回答"]
    F --> J["天气卡片 / 引用"]

    I --> K["TTS<br/>文字转语音"]
    K --> L["音频播放"]

    style F fill:#dbeafe,stroke:#2563eb
    style D fill:#fce7f3,stroke:#db2777
    style K fill:#fce7f3,stroke:#db2777
```

| 能力 | 本次实现 |
|---|---|
| 图片输入 | 上传、拖拽、剪贴板粘贴 |
| 图片理解 | 截图分析、图片翻译、图片问答 |
| 语音输入 | 点击麦克风录音、识别、编辑、发送 |
| 语音输出 | 点击朗读、暂停、停止 |
| 多模态组合 | 图片 + 文字、图片 + 语音 |
| 历史记录 | 保存图片关联及语音识别文本 |
| 实时语音通话 | 后续迭代 |

语音供应商优先验证 DeepSeek 官方接口，若账号能力或效果不满足要求，再评估阿里云百炼等方案。ASR、TTS 均通过统一接口隔离供应商。

---

## 七、技术栈最终选型

| 技术领域 | 选型 | 作用 |
|---|---|---|
| 后端 | Java 21 + Spring Boot | 核心业务架构 |
| AI 框架 | Spring AI | 模型及工具协议接入 |
| Agent Runtime | Java 轻量 Harness | 自主执行循环 |
| 大模型 | DeepSeek Flash | 文本、翻译、视觉、工具决策 |
| 工具协议 | Function Calling | 模型选择工具 |
| MCP | Spring AI MCP Client / Server | 标准化工具扩展 |
| MCP 传输 | Streamable HTTP | 支持本地与远程服务 |
| 联网搜索 | DeepSeek Search API | 获取外部资料 |
| 网页阅读 | DeepSeek Fetch API | 阅读并总结原文 |
| 天气 | 和风天气 API | 提供真实天气数据 |
| 语音 | 云端 ASR / TTS | 语音识别与合成 |
| 前端 | Vue3 + TypeScript | 沿用现有架构 |
| 实时通信 | SSE | 回答及工具执行事件 |
| 数据库 | PostgreSQL | 会话、配置、调用记录 |
| 附件 | 本地受控文件存储 | 图片附件管理 |

---

## 八、本次需要新增的数据模型

优先复用现有应用、会话、轮次、运行实例和模型调用记录。

| 建议新增表 | 中文名称 | 作用 |
|---|---|---|
| `mcp_server` | MCP 服务配置表 | 管理连接地址、协议和凭证引用 |
| `agent_tool` | 工具注册表 | 管理工具描述和参数 Schema |
| `application_tool` | 应用工具授权表 | 控制不同应用可以使用的工具 |
| `harness_tool_execution` | 工具执行记录表 | 保存调用参数摘要、耗时、状态 |
| `harness_attachment` | 会话附件表 | 管理图片与消息关联 |

最终表结构在 Plan 阶段结合现有数据库确定，新增表同步接入开发者中心的关系图、字段中文注释和脱敏数据查询。

---

## 九、本次实施顺序

统一作为 **014 一个迭代**，内部拆分任务，每个阶段独立运行验证。

| 任务 | 实现内容 | 核心验收标准 |
|---|---|---|
| T14-01 | 模型及供应商能力验证 | 确认视觉、工具调用、搜索、语音接口可用性 |
| T14-02 | 通用 Agent 与 Runtime | 无知识库、无 Ollama 依赖的独立对话 |
| T14-03 | Agent Loop | 支持模型自主选择工具与多轮执行 |
| T14-04 | 多模态输入 | 图片理解、翻译、多轮追问 |
| T14-05 | MCP Client / Server | 天气查询完整链路 |
| T14-06 | 联网搜索与网页总结 | 多来源回答、真实引用 |
| T14-07 | 工具及 MCP 管理 | 动态发现、授权、禁用、扩展 |
| T14-08 | 语音输入输出 | 录音识别、朗读回答 |
| T14-09 | 开发者中心 | 可查看执行步骤、工具参数摘要及耗时 |
| T14-10 | 综合验收 | 多模态、语音、多工具组合调用 |

---

## 十、最终验收场景

### 场景一：天气查询

> 深圳明天天气怎么样，适合骑行吗？

验证 Agent Loop、Function Calling、MCP、真实天气数据及天气卡片。

### 场景二：多模态翻译

上传一张英文技术文档截图。

> 帮我翻译这张图片，保留技术术语，并结合 Java 给我解释一下。

验证视觉模型、翻译能力及历史图片追问。

### 场景三：联网搜索总结

> 帮我搜索 DeepSeek Harness 的最新官方资料，总结其技术架构、核心设计理念，并附上参考链接。

验证搜索工具、网页阅读、多轮工具调用、信息总结及引用真实性。

### 场景四：语音交互

通过麦克风提问：

> 帮我查一下杭州后天的天气。

验证 ASR → Agent Loop → MCP → DeepSeek → TTS 完整链路。

### 场景五：综合验收

上传一张旅游攻略截图，通过语音提问：

> 帮我翻译图片里的内容，查询这个景点明天的天气，再联网搜索最新开放时间和门票价格，最后用语音告诉我。

验证整个通用 Agent 的综合执行能力。

### 场景六：MCP 扩展验收

额外接入一个测试 MCP Server：

- 中台动态发现新工具。
- 为通用 Agent 授权。
- Agent 能够自主调用新工具。
- 禁用工具后无法继续调用。
- 不修改中台业务代码。
- 不重新部署中台。
- 原有其他工具正常运行。

---

**本次最终架构决策就是：一个通用 Agent、三个初始工具、一套 Java Agent Loop、一套可扩展 MCP 管理体系、一套多模态输入输出能力。**

保持现有 Java 主体架构，仅新增一个 MCP Server。既能够满足实际使用需求，也为你后续开发企业级故障巡检 Agent 打好基础。

当前为最终建议方案，尚未修改工程代码。