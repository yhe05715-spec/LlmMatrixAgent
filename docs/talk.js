"use strict";

const repo = "https://github.com/yhe05715-spec/LlmMatrixAgent/blob/v0.1.1/";
const evidence = "specs/001-jpush-support-mvp/evidence/20261227/";
const slides = [
  {
    id: "intro", label: "项目与问题", time: "30 秒", title: "把企业文档变成可追溯的问答",
    summary: "LlmMatrixAgent 是 Java 21 / Spring Boot / Spring AI 的开源 AI 中台。用极光推送客服演示 RAG，用通用 Agent 演示模型如何调用天气和联网工具。",
    flow: [["管理者", "维护知识与文档版本"], ["业务 Agent", "按应用权限找证据"], ["访客", "收到回答和原文出处"]],
    cards: [["首选讲法", "选一个问题串起整套系统：极光推送的 time_to_live 怎么配？"], ["第二条业务线", "通用助手使用工具解决天气、翻译和联网总结等任务。"]],
    speak: "我用客服做切入点。维护者上传产品文档，访客提问后，系统先查证据，再按策略回答。整个链路能查到文档版本和模型调用记录。通用助手用于验证中台能力也能支持工具型应用。",
    questions: [["为什么抽一个中台？", "第二个应用接入后可以复用检索、模型与工具权限规则。应用仍独立维护自己的页面、会话和编排。只有单应用时，额外进程和网络调用会增加维护成本。"]]
  },
  {
    id: "architecture", label: "四层架构", time: "70 秒", title: "从浏览器到数据和模型",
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
    flow: [["确定范围", "应用绑定库、当前生效文档"], ["混合检索", "向量相似度与标识符匹配"], ["按证据回答", "返回引用，证据不足则追问或拒答"]],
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
    flow: [["模型提出工具调用", "例如查询某个城市的天气"], ["中台复核授权", "校验工具、参数和目标"], ["消费工具结果", "回到模型生成总结并记录状态"]],
    cards: [["DeepSeek Tool Calling", "模型用结构化参数请求工具，Java Runtime 控制步数、结束条件与错误。Harness 是可选本地 Runtime。"], ["MCP Streamable HTTP", "中台发现并调用天气 MCP；联网搜索与抓取有授权和访问边界。"], ["实时界面", "SSE 返回可见的执行阶段、工具状态和回答；搜索总结可带来源。"], ["输入与输出", "有文本、图片与语音路径；ASR/TTS 与工具调用分别观测，对当前验收范围以文档为准。"]],
    links: [["通用助手实现与证据", repo + "docs/specs/014-general-multimodal-agent/plan.md"], ["Harness 接入边界", repo + "docs/specs/015-deepseek-harness/spec.md"]],
    speak: "我会用查天气举例。模型提出用什么工具，平台再检查应用能否用、参数是否合法，之后把结果交给模型。工具失败也会返回明确状态。Harness 在这里是用于对比的可选 Runtime。",
    questions: [["只要接进 MCP，模型就能调用任何工具吗？", "工具发现和应用授权是两件事。新工具由应用授权后才可调用，运行时仍检查参数和目标。"]]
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
      ["02 · 应用服务", ["Java Runtime · Agent Loop 与步数限制", "tools"], ["DeepSeek Harness · 可选本地 Runtime", "tools"]],
      ["03 · AI 中台", ["模型代理 · 转发 DeepSeek Tool Calling", "tools"], ["工具注册、授权与参数校验", "operations"]],
      ["04 · 模型与工具", ["天气 MCP · Streamable HTTP", "tools"], ["搜索 / 网页读取 · DeepSeek 云端生成", "tools"]]
    ],
    edges: ["会话请求进入选定的 Runtime，并通过 SSE 回传进度", "循环内经中台请求模型和工具；每次执行复核授权", "工具结果交回运行时，再进入下一轮模型或结束"]
  }
];
let activeArchitecture = architectureViews[0].id;

const byId = new Map(slides.map(slide => [slide.id, slide]));
const defaultOrder = slides.map(slide => slide.id);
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

function renderStage(slide) {
  const stage = $("stage");
  const title = element("h1", slide.title);
  title.id = "slide-title";
  stage.replaceChildren(element("p", slide.time, "eyebrow"), title, element("p", slide.summary, "summary"));
  if (slide.architecture) stage.append(architecture());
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
  stage.append(cards);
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
  const index = order.indexOf(active);
  $("steps").replaceChildren(...order.map((id, i) => {
    const item = link(byId.get(id).label, "#" + id);
    item.prepend(element("span", String(i + 1).padStart(2, "0"), "step-num"));
    if (id === active) item.setAttribute("aria-current", "step");
    return item;
  }));
  $("position").textContent = (index + 1) + " / " + order.length;
  $("progress").firstElementChild.style.width = ((index + 1) / order.length * 100) + "%";
  $("previous").disabled = $("move-up").disabled = index === 0;
  $("next").disabled = $("move-down").disabled = index === order.length - 1;
  renderStage(byId.get(active));
}

function navigate(delta) {
  const id = order[order.indexOf(active) + delta];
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
