"use strict";

const repo = "https://github.com/yhe05715-spec/LlmMatrixAgent/blob/v0.1.1/";
const evidence = "specs/001-jpush-support-mvp/evidence/20261227/";
const slides = [
  {
    id: "intro", label: "整体架构", time: "30 秒", title: "一个 AI 中台，两类 Agent",
    summary: "Java 21 · Spring Boot · Spring AI",
    cards: [],
    speak: "我用两个场景验证这套中台。看左边，管理员发布文档。中间的客服拿到问题，先查证据再回答。右边的通用 Agent 由 Harness 管理执行过程，模型可以提出工具调用，中台再校验授权。两者共用模型服务，业务编排各自独立。下面我用一个推送参数和一次天气查询，分别走一遍。",
    questions: [["为什么抽一个中台？", "第二个应用接入后可以复用检索、模型与工具权限规则。应用仍独立维护自己的页面、会话和编排。只有单应用时，额外进程和网络调用会增加维护成本。"]]
  },
  {
    id: "architecture", label: "服务调用边界", time: "70 秒", title: "从浏览器到数据和模型",
    summary: "切换总览、RAG 客服与通用 Agent，沿箭头讲清调用方向。点击模块可以展开对应章节。",
    architecture: true,
    cards: [["共享边界", "两种 Agent 共用中台模型调用与应用治理。客服使用检索，通用助手按任务调用授权工具。"], ["管理入口", "管理台直接调用本机管理 API。知识库和供应商凭据由中台管理，Agent 通过 HTTP 接入。"]],
    links: [["查看原始四层架构图", "specs/001-jpush-support-mvp/assets/极光推送客服-四层架构.png"], ["代码与模块边界", repo + "docs/architecture/project-layout.md"]],
    speak: "先指出两条入口。一条是只对本机开放的知识管理台，一条是访客聊天。应用拿凭据调中台；模型密钥留在中台侧。知识服务可以走模型调用模块做 Embedding，向量查询仍由知识服务发起。",
    questions: [["为什么不用独立网关和更多微服务？", "当前调用规模下，将检索和模型调用放在同一个中台更容易部署和定位。只有需要独立扩缩容、多平台统一配额或故障隔离时，再引入独立网关。"]]
  },
  {
    id: "ingestion", label: "文档入库", time: "60 秒", title: "上传成功后，还要等新版本可检索",
    summary: "从管理台上传公开 Markdown，处理任务记录每个阶段。只有分块和向量化完成后，检索才切到新版本。",
    flow: [["上传并校验", "记录文档、版本与入库任务"], ["解析与向量化", "保留标题、行号和原文片段"], ["自动发布", "写入片段并切换生效版本"]],
    cards: [["中台技术", "Spring Boot 持久化入库任务；Markdown 按章节和行号切片；Spring AI 调用 Embedding；pgvector 存向量。"], ["版本与失败", "文档版本、任务和片段分别落库。发布时切生效指针，向量化失败时保留旧版。"]],
    shots: [["知识管理台 · 文档与任务状态", evidence + "admin.png"]],
    links: [["字段与表关系", repo + "docs/architecture/data-model.md"]],
    speak: "我会先指给面试官看文档列表的版本和任务状态，再解释为什么任务失败不会把旧版下掉。切片是以标题和内容结构为依据，向量模型负责把切片转换成向量。",
    questions: [["为什么不直接覆盖已有文档？", "原内容仍在给访客服务。把新内容放进独立版本，完成后再切生效指针，可避免半成品被检索，也能解释一条引用来自哪个版本。"], ["换 Embedding 模型怎么办？", "同样的维度不代表同一个向量空间。新库应重新向量化，核对模型与索引的配置后再切换。"]]
  },
  {
    id: "rag", label: "RAG 问答", time: "75 秒", title: "先找得到证据，再组织答案",
    summary: "以「推送时如何设置 time_to_live？」为例。标识符检索保留参数名的精确匹配，向量检索补足口语表达，再融合两路排名。",
    diagram: {
      title: "架构图 A · 公开知识库智能客服",
      rows: [
        { label: "① 请求入口", nodes: [["访客 Web", "提问 / 恢复会话"], ["客服 Agent", "校验归属 · 组织问题"], ["AI 中台检索 API", "应用凭据 · 绑定知识库"]]},
        { label: "② 中台召回", nodes: [["查询向量化", "Spring AI → Ollama Embedding"], ["pgvector + 标识符", "仅取授权库和当前生效版本"], ["RRF 融合", "返回片段、版本和原文定位"]]},
        { label: "③ 客服作答", nodes: [["客服 Agent", "检查证据是否充足"], ["证据充足", "按配置提取原文或经中台生成"], ["访客 Web", "回答和引用来源"]]}
      ],
      handoffs: ["调用检索 API 后，在中台执行召回", "检索响应把证据和版本返回客服"],
      branch: "证据不足 → 追问或拒答。原文引用来自已授权且生效的知识片段。"
    },
    cards: [["中台召回", "pgvector 余弦相似度召回，技术标识符匹配补足参数名，按 RRF 融合。"], ["客服编排", "检查证据后按需请求模型生成，并显示带来源的答案；会话和访客流式体验由业务 Agent 管理。"]],
    shots: [["客服 Agent · 回答及文档来源", evidence + "chat.png"]],
    links: [["客服技术方案", repo + "docs/specs/001-jpush-support-mvp/plan.md"]],
    speak: "请看引用卡片，这里能回到原文。技术问答里参数名很重要，所以我保留标识符检索。两路排序前都限定授权的知识库和已生效版本，避免不该参与排名的内容挤占结果。",
    questions: [["检索不准和生成不准怎么分开排查？", "先看正确片段是否进入候选和前几名。没进候选就检查切片、索引、权限和召回。证据已命中但答案不准时，再查提示词、证据拼接和回答引用。"]]
  },
  {
    id: "session", label: "会话、轮次与 SSE", time: "55 秒", title: "刷新后仍能接着聊",
    summary: "匿名浏览器通过服务端 Cookie 关联会话归属，页面刷新后读取历史。SSE 展示执行进度、回答片段和结束状态。",
    flow: [["sessionId", "标识一段对话"], ["turnId", "标识一次提问及处理结果"], ["traceId", "串联跨服务诊断记录"]],
    cards: [["遇到断线", "连接断开后可按轮次读状态，避免把传输中断误当执行失败。"], ["展示哪些过程", "展示可观测的处理阶段、工具状态和来源。"]],
    links: [["查看会话数据流图解", "learning/index.html"]],
    speak: "我会区分三个 ID。会话表示一串对话，轮次表示一次问题，Trace 用于定位跨服务过程。SSE 是实时传输，刷新后的恢复依赖服务端存储以及归属校验。",
    questions: [["拿到 sessionId 就能读到历史吗？", "读取还要通过归属校验。匿名 Cookie 仅提供当前浏览器的连续性，清除 Cookie 或换设备后无法凭这一机制认领旧会话。"]]
  },
  {
    id: "tools", label: "通用 Agent 与 MCP", time: "65 秒", title: "从回答问题到调用工具",
    summary: "通用助手执行受控模型与工具循环。中台按应用授权代理工具，天气可通过独立 MCP Server 接入。",
    diagram: {
      title: "架构图 B · 通用 Agent 工具调用",
      rows: [
        { label: "① 决定下一步", nodes: [["通用助手 Web", "提交问题 · SSE 接收进度"], ["Java Agent Loop", "会话 Runtime · 步数与时限"], ["中台 → DeepSeek", "返回回答或 tool_calls"]]},
        { label: "② 执行工具", nodes: [["Agent Loop", "解析工具名与参数"], ["中台工具代理", "复核应用授权、参数与目标"], ["天气 MCP / 联网工具", "执行调用并返回结构化结果"]]},
        { label: "③ 反馈与输出", nodes: [["工具结果回到 Agent Loop", "加入当前消息上下文"], ["再次请求模型", "继续调用工具或生成总结"], ["通用助手 Web", "SSE 回答、状态与可用来源"]]}
      ],
      handoffs: ["模型返回 tool_calls 时进入工具链", "工具结果回到 Agent Loop 继续执行"],
      branch: "模型直接返回答案时可结束。Java Runtime 最多执行 8 轮模型调用；可选 Harness 仍通过中台接入。"
    },
    cards: [["DeepSeek Tool Calling", "模型用结构化参数请求工具，Java Runtime 控制步数、结束条件与错误。Harness 是可选本地 Runtime。"], ["MCP Streamable HTTP", "中台发现并调用天气 MCP；联网搜索与抓取有授权和访问边界。"], ["实时界面", "SSE 返回可见的执行阶段、工具状态和回答；搜索总结可带来源。"], ["输入与输出", "有文本、图片与语音路径；ASR/TTS 与工具调用分别观测，对当前验收范围以文档为准。"]],
    links: [["Harness 工程思想", "#harness"], ["DeepSeek Harness 专图", "#deepseek-harness"], ["通用助手实现与证据", repo + "docs/specs/014-general-multimodal-agent/plan.md"]],
    speak: "我会用查天气举例。模型提出用什么工具，平台再检查应用能否用、参数是否合法，之后把结果交给模型。工具失败也会返回明确状态。Harness 在这里是用于对比的可选 Runtime。",
    questions: [["只要接进 MCP，模型就能调用任何工具吗？", "工具发现和应用授权是两件事。新工具由应用授权后才可调用，运行时仍检查参数和目标。"]]
  },
  {
    id: "harness", label: "Harness 工程思想", time: "55 秒", title: "Harness 让 Agent 运行可控、可查、可评测",
    summary: "把一次模型调用变成一轮可管理的 Agent 执行。运行时组织上下文和循环，Java 应用保留会话、授权和执行边界。",
    flow: [["准备", "核对会话归属和运行时，组装本轮上下文"], ["执行", "模型提议动作，运行时调度，中台检查权限"], ["结束", "回传回答与状态，记录 Trace、工具结果状态和用量"]],
    cards: [
      ["上下文与持久化", "Java 管会话、历史与附件；每次执行只传当前轮所需上下文，两个 Runtime 的会话隔离。"],
      ["执行与收敛", "有界 Agent Loop。模型返回最终回答、达到上限或发生错误时结束；工具按显式授权执行。"],
      ["失败语义", "可观测失败优于静默切换 Runtime。对于以后可能发邮件这类工具，需另外设计幂等键与人工确认。"],
      ["可观测与评测", "用 traceId 关联模型、工具、耗时与脱敏上下文。分别评估模型提议、实际派发和任务结果。"]
    ],
    links: [["看 DeepSeek Harness 接入图", "#deepseek-harness"], ["Runtime 观测范围", repo + "docs/specs/016-harness-observability/spec.md"]],
    speak: "面试时我会先把 Harness 说成围绕模型的一组执行与治理机制，再举例。比如用户问「明天天气如何」但没给城市，模型可能仍提议查天气。平台先检查城市信息，缺失时拦截并追问。模型选择和实际执行必须分开观察。Java 默认 Runtime 也实现这套思想，DeepSeek Harness 是另一种 Loop 实现。",
    questions: [["为什么重试不能只靠模型判断？", "模型生成结果与实际工具执行存在分界，断线或超时可能只丢失响应。当前通用工具是只读的；未来副作用工具需要幂等与审计，才能安全判定是否补偿或重试。"], ["该如何比较两个 Runtime？", "固定模型和同一批任务，对比工具选择、实际派发、最终任务正确性、延迟和 token。小样本用于发现边界案例，需要更全面的数据才适合选默认运行时。"]]
  },
  {
    id: "deepseek-harness", label: "DeepSeek Harness 架构", time: "65 秒", title: "DeepSeek Harness 如何接入 Java 中台",
    summary: "Windows 本地显式启用 dsh。项目固定官方 Agent Loop 依赖，由 Java 为每轮启动 Node worker，并通过标准输入输出交换 JSON 消息。",
    diagram: {
      title: "架构图 C · Java × DeepSeek Harness",
      rows: [
        { label: "① Java 持有执行边界", nodes: [["通用助手 Web", "选择 DeepSeek Harness"], ["Java 通用 Agent", "会话归属、历史、附件、SSE"], ["DeepSeekHarnessRuntime", "启动单轮 Node 子进程 · 初始化授权工具"]]},
        { label: "② Node 执行 Agent Loop", nodes: [["worker.mjs", "通过 stdin/stdout 逐行交换 JSON"], ["Cordis + 官方 dsh Agent Loop", "编排模型调用与工具返回"], ["matrix-platform 桥接插件", "向 Java 发出 model / tool 消息"]]},
        { label: "③ Java 代理上游调用", nodes: [["Java 校验并派发", "复核工具和参数 · 记录执行事件"], ["AI 中台 API", "调用 DeepSeek；天气通过 MCP，支持搜索和网页读取"], ["结果回到 worker", "进入下一轮或返回最终结果给 Java，经 SSE 回传"]]}
      ],
      handoffs: ["Java 把本轮上下文和工具白名单交给 worker", "worker 走进程桥接访问中台能力，权限与凭据留在 Java 和中台侧"],
      branch: "Java Runtime 为默认；dsh 本地按会话显式选择。进程限制用于纵深防护，dsh 失败不自动切换 Runtime。"
    },
    cards: [
      ["引入范围", "固定 dsh-v0.4.0-rc.1 的 Agent Loop 与相关插件。每轮子进程有额外开销，公开版本作为本地实验。"],
      ["工具边界", "只读白名单包含天气、搜索与网页读取。Node worker 通过 Java 桥接发起请求，供应商凭据留在中台或工具服务。"]
    ],
    links: [
      ["Java Runtime 桥接源码", repo + "llm-matrix-agent/llm-matrix-agent-server/src/main/java/io/llmmatrix/agent/portal/DeepSeekHarnessRuntime.java"],
      ["Node worker 源码", repo + "llm-matrix-harness/worker.mjs"],
      ["版本、权限与本地启动", repo + "docs/specs/015-deepseek-harness/plan.md"],
      ["Java 与 dsh 小样本评测", repo + "docs/specs/019-runtime-evaluation/acceptance.md"]
    ],
    speak: "沿图讲三个边界。Java 管会话和客户端连接；Node worker 跑官方 Loop；模型或工具请求通过标准输入输出回到 Java，再由中台调用上游。真实小样本里，Java 和 dsh 都完成了首轮四题请求，但任务评分存在差异，不能据此推断哪个更强。默认保留 Java，因为 dsh 当前每轮启动子进程，仍是本地实验。",
    questions: [["跨进程为什么用 JSON 行协议？", "对本地一轮一进程的实验，它便于调试、明确消息类型，也省去额外监听端口。代价是每轮启动成本，以及需要处理超时、退出和流协议失败。"], ["你如何验证它真的走了 Harness？", "用开发者中心按 trace 对照 Runtime、工具执行顺序、供应商用量和终止原因，并用小样本做 Java/dsh 对照，缺失数据标记未采集。"]]
  },
  {
    id: "operations", label: "权限、排障与评测", time: "55 秒", title: "用调用记录定位问题",
    summary: "应用凭据识别调用方，知识库绑定与工具授权限制可用能力，访客 Cookie 约束会话归属。",
    flow: [["确认范围", "应用状态、知识绑定、用户会话"], ["检查 Trace", "检索、模型调用、工具执行与耗时"], ["核对评测", "验证引用、失败行为及本轮变化"]],
    cards: [["机密请求", "私有模型路径故障时拒绝回退云端；生产管理入口需控制网络访问。"], ["监控边界", "Trace 和评测展示用于诊断，凭据与原始敏感输入应留在受控流程内。"]],
    links: [["本机评测中心验收", repo + "docs/specs/020-evaluation-center/acceptance.md"]],
    speak: "遇到答错，我先确定调用应用和知识范围，再定位检索候选和模型记录。我会说明本机评测中心展示固定的脱敏报告。新的评测依旧需要单独运行。",
    questions: [["应用 Key 能代替用户权限吗？", "应用 Key 只证明调用应用身份。会话归属在访客侧校验；企业用户级授权与组织治理需要额外实现。"], ["你怎么证明项目是可用的？", "展示真实本地证据、专项验收和失败场景。生产稳定性和高并发容量需要单独测量。"]]
  },
  {
    id: "deploy", label: "部署与复盘", time: "45 秒", title: "用单机部署收尾",
    summary: "公开版本提供 Linux Docker Compose 和 Windows 原生开发步骤。项目展示页托管在 GitHub Pages。",
    flow: [["配置", "设置数据库与模型凭据"], ["启动", "检查服务健康和数据库初始化"], ["验收", "上传、问答、引用、故障排查"]],
    cards: [["部署边界", "访客入口可通过 HTTPS 提供服务；无登录的管理台只经本机或 SSH 隧道访问。"], ["下一步取舍", "有稳定使用需求后，再评估镜像自动构建、数据库备份演练和生产容量。"]],
    links: [["Linux 部署手册", repo + "deploy/README.md"], ["Windows 开发指南", repo + "docs/development/getting-started.md"], ["项目展示站", "./"]],
    speak: "最后用一句话收尾：我做的是从公开文档入库到可引用回答的完整链路，能定位失败，也验证了同一个中台如何支持工具型助手。单机 Compose 是公开版本的部署路径。",
    questions: [["为什么没上 Kubernetes？", "单机可以用 Compose 覆盖开发和低并发部署。明确有多机调度、故障隔离或独立扩容需求后，再投入 Kubernetes。"]]
  }
];

const architectureViews = [
  {
    id: "overview", title: "四层总览",
    layers: [
      ["01 · 用户入口", ["访客 Web · 聊天与 SSE", "session"], ["本机管理台 · 知识与诊断", "ingestion"]],
      ["02 · 应用服务", ["客服 Agent · 会话、RAG 编排", "rag"], ["通用 Agent · Java Agent Loop", "tools"]],
      ["03 · AI 中台", ["知识入库、混合检索、Spring AI", "ingestion"], ["应用凭据、模型调用、工具授权", "operations"]],
      ["04 · 模型与数据", ["PostgreSQL + pgvector · 知识索引", "rag"], ["Ollama / DeepSeek · 模型 · 天气 MCP 服务", "tools"]]
    ],
    edges: ["访客 Web → 业务 Agent；管理台直接 → 中台管理 API", "客服走检索与生成 API；通用助手走模型与工具 API", "中台查询 pgvector，并调用已配置的模型服务和工具"]
  },
  {
    id: "customer", title: "RAG 智能客服",
    layers: [
      ["01 · 用户入口", ["访客 · time_to_live 怎么配？", "rag"], ["管理台 · 上传公开 Markdown", "ingestion"]],
      ["02 · 应用服务", ["客服 Agent · 整理问题、判断证据", "rag"], ["会话归属 · 历史与引用", "session"]],
      ["03 · AI 中台", ["入库 · 切片 → 向量化 → 发布", "ingestion"], ["检索 · 权限过滤 → 双路召回 → RRF", "rag"]],
      ["04 · 模型与数据", ["pgvector · 向量、片段、生效版本", "ingestion"], ["Ollama Embedding · DeepSeek 可选生成", "rag"]]
    ],
    edges: ["访客提问进入客服；管理员上传直达入库 API", "客服先查证据，足够时按配置请求生成", "文档和查询共用同一向量空间；引用随回答回到访客页"]
  },
  {
    id: "general", title: "通用 Agent",
    layers: [
      ["01 · 用户入口", ["通用助手 Web · 文本 / 图片 / 语音", "tools"], ["SSE · 状态、工具结果、回答", "session"]],
      ["02 · 应用服务", ["Java Runtime · Agent Loop 与步数限制", "tools"], ["DeepSeek Harness · 可选本地 Runtime", "deepseek-harness"]],
      ["03 · AI 中台", ["模型代理 · 转发 DeepSeek Tool Calling", "tools"], ["工具注册、授权与参数校验", "operations"]],
      ["04 · 模型与工具", ["天气 MCP · Streamable HTTP", "tools"], ["搜索 / 网页读取 · DeepSeek 云端生成", "tools"]]
    ],
    edges: ["会话请求进入选定的 Runtime，并通过 SSE 回传进度", "循环内经中台请求模型和工具；每次执行复核授权", "工具结果交回运行时，再进入下一轮模型或结束"]
  }
];
let activeArchitecture = architectureViews[0].id;

const byId = new Map(slides.map(slide => [slide.id, slide]));
const defaultOrder = slides.map(slide => slide.id);
const interviewOrder = ["intro", "architecture", "rag", "tools", "harness", "deepseek-harness", "deploy"];
const key = "llm-matrix-interview-order-v1";
const $ = id => document.getElementById(id);

function restoreOrder() {
  try {
    const saved = JSON.parse(localStorage.getItem(key));
    if (Array.isArray(saved) && saved.length === slides.length
        && new Set(saved).size === slides.length && saved.every(id => byId.has(id))) return saved;
  } catch { /* Storage can be disabled. */ }
  return [...defaultOrder];
}

let order = restoreOrder();
let active = byId.has(location.hash.slice(1)) ? location.hash.slice(1) : defaultOrder[0];
let notes = false;
let presenting = false;
let editing = false;
let quick = false;

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function link(text, url) {
  const anchor = element("a", text);
  anchor.href = url;
  return anchor;
}

function architecture() {
  const section = element("section", "", "architecture");
  const options = element("div", "", "architecture-options");
  options.setAttribute("role", "group");
  options.setAttribute("aria-label", "架构视图");
  const map = element("ol", "", "map");
  function show(view) {
    activeArchitecture = view.id;
    for (const button of options.children) button.setAttribute("aria-pressed", button.dataset.view === view.id);
    map.setAttribute("aria-label", view.title);
    map.replaceChildren(...view.layers.map(([label, ...nodes], index) => {
      const item = element("li");
      const layer = element("div", "", "layer");
      layer.append(element("b", label), ...nodes.map(([text, id]) => link(text, "#" + id)));
      item.append(layer);
      if (view.edges[index]) item.append(element("p", "↓ " + view.edges[index], "edge"));
      return item;
    }));
  }
  for (const view of architectureViews) {
    const button = element("button", view.title);
    button.type = "button";
    button.dataset.view = view.id;
    button.addEventListener("click", () => show(view));
    options.append(button);
  }
  section.append(options, map);
  show(architectureViews.find(view => view.id === activeArchitecture));
  return section;
}

function agentDiagram(diagram) {
  const figure = element("figure", "", "agent-diagram");
  figure.append(element("figcaption", diagram.title));
  diagram.rows.forEach(({ label, nodes }, index) => {
    const lane = element("section", "", "diagram-lane");
    lane.append(element("h2", label));
    const chain = element("ol", "", "diagram-chain");
    for (const [name, detail] of nodes) {
      const node = element("li");
      node.append(element("b", name), element("span", detail));
      chain.append(node);
    }
    lane.append(chain);
    figure.append(lane);
    if (diagram.handoffs[index]) {
      figure.append(element("p", "↓ " + diagram.handoffs[index], "diagram-handoff"));
    }
  });
  figure.append(element("p", diagram.branch, "diagram-branch"));
  return figure;
}

function systemMap() {
  const map = $("system-map").content.firstElementChild.cloneNode(true);
  const captions = {
    all: "两类 Agent 共用中台。客服按证据回答，通用 Agent 由运行时控制模型与工具循环。",
    load: "管理台上传 → 中台切片 → Ollama 向量化 → 写入 pgvector，完成后再发布版本。",
    rag: "客服先向中台检索 → 向量与标识符双路召回 → 证据充足才作答，并返回引用。",
    tool: "运行时请求模型 → 中台复核工具授权 → 执行并回传结果 → 运行时决定继续或结束。"
  };
  const buttons = map.querySelectorAll("[data-path]");
  function highlight(path) {
    for (const button of buttons) button.setAttribute("aria-pressed", button.dataset.path === path);
    for (const part of map.querySelectorAll("[data-via]")) {
      part.classList.toggle("inactive", path !== "all" && !part.dataset.via.split(" ").includes(path));
    }
    map.querySelector(".path-caption").textContent = captions[path];
  }
  for (const button of buttons) button.addEventListener("click", () => highlight(button.dataset.path));
  highlight("all");
  return map;
}

function renderStage(slide) {
  const stage = $("stage");
  const title = element("h1", slide.title);
  title.id = "slide-title";
  stage.replaceChildren(element("p", slide.time, "eyebrow"), title, element("p", slide.summary, "summary"));
  stage.classList.toggle("opening", slide.id === "intro");
  if (slide.id === "intro") stage.append(systemMap());
  if (slide.architecture) stage.append(architecture());
  if (slide.diagram) stage.append(agentDiagram(slide.diagram));
  if (slide.flow) {
    const flow = element("ol", "", "pipeline");
    for (const [name, detail] of slide.flow) {
      const item = element("li");
      item.append(element("b", name), element("span", detail));
      flow.append(item);
    }
    stage.append(flow);
  }
  const cards = element("dl", "", "cards");
  for (const [name, detail] of slide.cards) {
    const card = element("div");
    card.append(element("dt", name), element("dd", detail));
    cards.append(card);
  }
  if (slide.cards.length) stage.append(cards);
  if (slide.shots || slide.links) {
    const evidence = element("div", "", "evidence");
    for (const [name, path] of slide.shots || []) {
      const anchor = link(name, path);
      const img = element("img");
      img.src = path;
      img.alt = name;
      anchor.prepend(img);
      evidence.append(anchor);
    }
    for (const [name, path] of slide.links || []) evidence.append(link(name + " ↗", path));
    stage.append(evidence);
  }
  const speaker = $("speaker");
  speaker.replaceChildren(element("h2", "讲稿提示"), element("p", slide.speak));
  for (const [question, answer] of slide.questions) {
    const entry = element("details");
    entry.append(element("summary", question), element("p", answer));
    speaker.append(entry);
  }
}

function render() {
  const route = quick ? interviewOrder : order;
  const index = route.indexOf(active);
  $("quick").setAttribute("aria-pressed", quick);
  $("quick").textContent = quick ? "完整路线" : "7 分钟路线";
  $("route-label").textContent = quick ? "面试路线 · 约 7 分钟" : "完整讲解 · 公开版本";
  $("reorder").hidden = quick;
  $("order-actions").hidden = quick || !editing;
  $("steps").replaceChildren(...route.map((id, i) => {
    const item = link(byId.get(id).label, "#" + id);
    item.prepend(element("span", String(i + 1).padStart(2, "0"), "step-num"));
    if (id === active) item.setAttribute("aria-current", "step");
    return item;
  }));
  $("position").textContent = (index + 1) + " / " + route.length;
  $("progress").firstElementChild.style.width = ((index + 1) / route.length * 100) + "%";
  $("previous").disabled = $("move-up").disabled = index === 0;
  $("next").disabled = $("move-down").disabled = index === route.length - 1;
  renderStage(byId.get(active));
}

function navigate(delta) {
  const route = quick ? interviewOrder : order;
  const id = route[route.indexOf(active) + delta];
  if (id) location.hash = id;
}

function saveOrder(message) {
  try { localStorage.setItem(key, JSON.stringify(order)); } catch { /* Storage can be disabled. */ }
  render();
  $("announce").textContent = message + " " + $("position").textContent;
}

function move(delta) {
  const index = order.indexOf(active);
  const target = index + delta;
  if (target < 0 || target >= order.length) return;
  order.splice(index, 1);
  order.splice(target, 0, active);
  saveOrder("当前步骤已移动至");
}

function toggleNotes() {
  notes = !notes;
  $("speaker").hidden = !notes;
  $("notes-toggle").setAttribute("aria-pressed", notes);
}

function togglePresentation() {
  presenting = !presenting;
  document.body.classList.toggle("presenting", presenting);
  $("present").setAttribute("aria-pressed", presenting);
  $("present").textContent = presenting ? "退出演讲" : "演讲模式";
  if (presenting && notes) toggleNotes();
}

$("previous").addEventListener("click", () => navigate(-1));
$("next").addEventListener("click", () => navigate(1));
$("notes-toggle").addEventListener("click", toggleNotes);
$("present").addEventListener("click", togglePresentation);
$("quick").addEventListener("click", () => {
  quick = !quick;
  if (quick && !interviewOrder.includes(active)) {
    active = interviewOrder[0];
    location.hash = active;
  }
  render();
});
$("reorder").addEventListener("click", () => {
  editing = !editing;
  $("reorder").setAttribute("aria-expanded", editing);
  $("order-actions").hidden = !editing;
});
$("move-up").addEventListener("click", () => move(-1));
$("move-down").addEventListener("click", () => move(1));
$("reset").addEventListener("click", () => {
  order = [...defaultOrder];
  saveOrder("已恢复默认顺序，当前步骤为");
});
window.addEventListener("hashchange", () => {
  const id = location.hash.slice(1);
  if (!byId.has(id) && id) return;
  active = id || defaultOrder[0];
  if (quick && !interviewOrder.includes(active)) quick = false;
  render();
  $("stage").focus({ preventScroll: true });
  if ($("stage").getBoundingClientRect().top < 0) {
    $("stage").scrollIntoView({ block: "start" });
  }
});
document.addEventListener("keydown", event => {
  if (event.defaultPrevented || event.ctrlKey || event.altKey || event.metaKey || event.shiftKey
      || event.target.closest?.("input, textarea, select, [contenteditable], summary")) return;
  if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
    event.preventDefault();
    navigate(event.key === "ArrowLeft" ? -1 : 1);
  } else if (event.key.toLowerCase() === "n") {
    toggleNotes();
  } else if (event.key === "Escape" && presenting) {
    togglePresentation();
  }
});
render();
