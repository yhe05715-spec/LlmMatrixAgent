# 需求演进台账

[项目首页](../README.md) · [整体目录规划](architecture/project-layout.md) · [新增需求模板](specs/_template.md)

产品需求、技术方案、架构图和验收证据统一在根目录的 `docs/` 管理。中台和客服共用同一个需求编号。服务内的 README 仅记录该服务的构建、配置和排障方法。

[架构总览](architecture/overview.md) · [Windows 开发指南](development/getting-started.md) · [AI 开发约定](../AGENTS.md)

[接口契约](../contracts/README.md) · [数据模型](architecture/data-model.md)

[交互学习台](learning/index.html) · [数据流练习](learning/guide.md) · [工程学习手册](learning/handbook.md) · [本机开发者中心](http://127.0.0.1:5173/#/developer)

## 当前需求

[案例解析 · “MA 是什么？”从 SSE 请求到检索拒答](specs/002-multi-knowledge-base-ma-agent/ma-question-trace.md)

| 编号 | 目标 | 状态 | 影响范围 | 方案与证据 |
|---|---|---|---|---|
| 020 | [本机评测中心](specs/020-evaluation-center/spec.md) | 已实施 · 专项验收通过 | 固定脱敏评测报告展示、Trace 导航 | [方案](specs/020-evaluation-center/plan.md) · [任务](specs/020-evaluation-center/tasks.md) · [验收](specs/020-evaluation-center/acceptance.md) |
| 019 | [Java 与 dsh 双 Runtime 小样本评测](specs/019-runtime-evaluation/spec.md) | 首轮保留 Java 天气澄清失败 · 修复后天气小样本两端通过 | Runtime 工具选择、多轮衔接、用量与时延检查 | [方案与报告命令](specs/019-runtime-evaluation/plan.md) · [任务](specs/019-runtime-evaluation/tasks.md) · [验收](specs/019-runtime-evaluation/acceptance.md) |
| 018 | [语音输入与会话安全](specs/018-voice-session-safety/spec.md) | 本机专项通过 · 实体设备/真人听感未验 | 录音取消/确认、ASR 回调隔离、TTS 控制 | [方案与验证](specs/018-voice-session-safety/plan.md) · [任务](specs/018-voice-session-safety/tasks.md) · [验收](specs/018-voice-session-safety/acceptance.md) |
| 017 | [本地 Open-Meteo 天气验收](specs/017-weather-provider/spec.md) | 本机非商用专项通过 · QWeather/生产未验 | 天气 MCP 供应商切换、真实数据、来源署名及时区 | [方案与本机操作](specs/017-weather-provider/plan.md) · [任务](specs/017-weather-provider/tasks.md) · [验收](specs/017-weather-provider/acceptance.md) |
| 016 | [通用 Agent 双 Runtime 可观测性](specs/016-harness-observability/spec.md) | 已实施 · 本机专项验收通过 | 开发者中心 trace、Runtime/轮次/工具/MCP 脱敏诊断 | [方案与验证指引](specs/016-harness-observability/plan.md) · [任务](specs/016-harness-observability/tasks.md) · [验收](specs/016-harness-observability/acceptance.md) |
| 015 | [DeepSeek Harness 本地 Runtime 评估](specs/015-deepseek-harness/spec.md) | 本机专项通过 · 保留可选实验，不设生产默认 | 通用助手可选 Runtime、受限中台插件、Windows 本地复验 | [方案与操作](specs/015-deepseek-harness/plan.md) · [任务](specs/015-deepseek-harness/tasks.md) · [验收](specs/015-deepseek-harness/acceptance.md) |
| 014 | [通用多模态 Agent](specs/014-general-multimodal-agent/spec.md) | 开发中 · 翻译 SSE 端到端通过，综合验收待完成 | 通用 Agent Runtime、平台模型/工具/语音 API、MCP Server | [方案与进度](specs/014-general-multimodal-agent/plan.md) · [任务](specs/014-general-multimodal-agent/tasks.md) · [验收](specs/014-general-multimodal-agent/acceptance.md) |
| 013 | [数据模型关系图](specs/013-data-relationships/spec.md) | 已实施 · 本机专项验收通过 | 开发者中心数据模型 | [方案](specs/013-data-relationships/plan.md) · [任务](specs/013-data-relationships/tasks.md) · [验收](specs/013-data-relationships/acceptance.md) |
| 012 | [动态接入与应用凭证](specs/012-dynamic-application-access/spec.md) | 已实施 · 本机专项验收通过 | 中台应用管理与公开调用 | [方案](specs/012-dynamic-application-access/plan.md) · [接入说明](specs/012-dynamic-application-access/integration.md) · [验收](specs/012-dynamic-application-access/acceptance.md) |
| 011 | [表数据预览](specs/011-table-data-preview/spec.md) | 已实施 · 专项验证通过 | 开发者中心数据模型 | [方案](specs/011-table-data-preview/plan.md) · [任务](specs/011-table-data-preview/tasks.md) · [验收](specs/011-table-data-preview/acceptance.md) |
| 010 | [中台开发者中心](specs/010-developer-center/spec.md) | 已实施 · 本机专项验收通过 | 中台诊断与学习手册 | [方案](specs/010-developer-center/plan.md) · [任务](specs/010-developer-center/tasks.md) · [验收](specs/010-developer-center/acceptance.md) |
| 009 | [数据流学习与调试](specs/009-learning-lab/spec.md) | 已实施 · 专项验证通过 | 离线学习页、本地只读诊断 | [方案](specs/009-learning-lab/plan.md) · [任务](specs/009-learning-lab/tasks.md) · [验收](specs/009-learning-lab/acceptance.md) |
| 008 | [MA 旅程步骤追问](specs/008-ma-journey-follow-up/spec.md) | 已实施 · 真实 SSE 验证通过 | MA 客服上下文和步骤正文检索 | [方案](specs/008-ma-journey-follow-up/plan.md) · [任务](specs/008-ma-journey-follow-up/tasks.md) · [验收](specs/008-ma-journey-follow-up/acceptance.md) |
| 007 | [客服与知识管理台界面](specs/007-workbench-ui/spec.md) | 已实施 · 专项验证通过 | 两套前端 | [方案](specs/007-workbench-ui/plan.md) · [任务](specs/007-workbench-ui/tasks.md) · [验收](specs/007-workbench-ui/acceptance.md) |
| 006 | [MA 转化问题与证据核对](specs/006-ma-conversion-evidence/spec.md) | 待评审 · 已完成基线诊断 | MA 问题理解、引用与评测 | [方案](specs/006-ma-conversion-evidence/plan.md) · [任务](specs/006-ma-conversion-evidence/tasks.md) · [诊断结果](specs/006-ma-conversion-evidence/acceptance.md) |
| 005 | [MA 产品定义与缩写检索](specs/005-ma-query-understanding/spec.md) | 已实施 · 专项验证通过 | MA 检索计划、证据校验、客服页 | [方案](specs/005-ma-query-understanding/plan.md) · [任务](specs/005-ma-query-understanding/tasks.md) · [对照实验](specs/005-ma-query-understanding/acceptance.md) |
| 004 | [Agent Harness 会话管理](specs/004-harness-session/spec.md) | 已实施 · 专项验证 | 客服会话、上下文、执行恢复 | [方案](specs/004-harness-session/plan.md) · [任务](specs/004-harness-session/tasks.md) · [验收](specs/004-harness-session/acceptance.md) · [实践依据与面试追问](specs/004-harness-session/review.md) |
| 003 | [匿名访客与浏览器会话历史](specs/003-anonymous-chat-history/spec.md) | 专项验证通过 | 客服前端、访客接口 | [方案](specs/003-anonymous-chat-history/plan.md) · [任务](specs/003-anonymous-chat-history/tasks.md) · [验收](specs/003-anonymous-chat-history/acceptance.md) |
| 002 | [多知识库与 EngageLab MA 客服](specs/002-multi-knowledge-base-ma-agent/spec.md) | 待验收 · 口径已收口 | 四工程、授权、网页导入、评测 | [方案](specs/002-multi-knowledge-base-ma-agent/plan.md) · [任务](specs/002-multi-knowledge-base-ma-agent/tasks.md) · [验收](specs/002-multi-knowledge-base-ma-agent/acceptance.md) · [口径决策](specs/002-multi-knowledge-base-ma-agent/decisions.md) |
| 001 | [极光推送公开文档问答](specs/001-jpush-support-mvp/spec.md) | 本地验收中 | 知识管理台、访客页、独立客服、中台、Windows 本地验收、Linux 部署脚本 | [技术方案](specs/001-jpush-support-mvp/plan.md) · [验收清单](specs/001-jpush-support-mvp/spec.md#acceptance) · [任务](specs/001-jpush-support-mvp/tasks.md) · [验收记录](specs/001-jpush-support-mvp/acceptance.md) |

**建议阅读顺序**　先看技术方案的四层图，再看对应验收清单。开始建工程时再读目录规划。

## 范围为什么发生变化

| 阶段 | 已形成的结论 | 对本期的影响 |
|---|---|---|
| 全量产品规划 | 统一模型、组织、知识、费用和多种 Agent 场景 | 作为长期方向保留 |
| 产品边界确认 | 中台对外提供能力，业务团队独立开发和运行 Agent | 客服与中台各有启动模块，不共用业务数据库 |
| 数据策略确认 | 公开对话默认 DeepSeek，机密任务走内网 Ollama | 私有链路隔离需要在首版验证 |
| MVP 收敛 | 首条业务链只做极光推送文档问答 | 两个服务、公开知识、最小用量、合成私有测试 |
| 2026-12-27 · 本地问答策略 | 小模型改写出现与引用相反的结论，local 默认选证据并展示原文。cloud 仍使用生成式回答 | [复测与限制](specs/001-jpush-support-mvp/acceptance.md)，保留首轮失败证据 |
| 2026-12-26 · 工作空间迁移 | LlmMatrixAgent 成为开发与需求维护入口 | 新需求按独立条目演进，旧版综合评审稿留在原处作历史参考 |
| 2026-12-26 · 首版技术选择 | 中台内置 Spring AI 调用服务。MyBatis-Plus 与 JdbcClient 按操作分工 | 新增[技术栈与理由](specs/001-jpush-support-mvp/plan.md#stack)，当时仅规划访客前端 |
| 2026-12-26 · RAG 闭环 | 首版加入独立知识管理前端 | 从页面上传到客服引用，补充异常重试和下架验证 |
| 首版管理体验 | 本机直达管理台，多选逐文件提交，成功即自动生效 | 无账号与审批，隔离公网访问；应用调用仍需凭据 |
| RAG 质量基线 | 结构化分块、标识符与向量召回、RRF、证据复核 | 增加 AC-11 本地质量评测，门槛待实测 |
| 运行环境 | Windows 原生单机，无需 WSL 或 Docker | Linux 脚本单独交付，不计入本地启动条件 |
| 部署交付 | 本地验证后推送 GitHub | 用户拉取源码执行[部署脚本](specs/001-jpush-support-mvp/plan.md#cloud)，无需云端验收 |

## 后续候选，不代表已排期

| 候选 | 什么时候再讨论 |
|---|---|
| 员工网页问答、带引用问答 API、部门共享 | 需要验证内部员工身份与同库复用时 |
| 独立 Java SDK、Starter | 第二个业务团队出现重复接入工作时 |
| 多供应商、LiteLLM、Nacos | 适配成本、部署数量或在线切换需求明确时 |
| 组织管理、预算与配额 | 试点需要多人审批、成本归属和限额策略时 |
| 故障巡检与受控修复 | 客服闭环稳定，准备引入第二个独立 Agent 时 |

## 一项需求如何演进

1. **登记**　候选进入讨论后，使用下一个未占用编号，在 `docs/specs/<编号>-<简短英文主题>/` 按 spec.md、plan.md、tasks.md、acceptance.md 分工建档，套用[模板](specs/_template.md)。有工单时在条目里关联，目录编号保持不变。
2. **评审**　先写问题、范围、排除项和验收例子。按最新讨论更新同目录技术方案，说明本期用到的技术、作用、选用原因和验收办法。未进入本期的组件只列为候选。长期模块边界变化同步更新[目录规划](architecture/project-layout.md)。
3. **确认与开发**　状态依次为「草案 → 方案评审 → 已确认 → 开发中 → 待验收 → 已验收」。只有明确确认并授权实施后才进入开发。暂停或取消保留原因。提交、合并请求和测试引用需求编号与验收编号。
4. **变更**　同一需求的小修订更新原文，并追加“旧约定 → 新约定、原因、影响的验收项”。已验收范围发生实质变化时新建条目，链接前置需求并标明替代范围。保留原验收记录，不用新结果覆盖旧结果。
5. **验收**　按编号记录真实、模拟或未执行，附证据与发现的问题。更新本页状态和条目状态。没有实际记录时保留未执行。

**示例**　未来新增“员工可查内部文档”时，另建需求，关联 001/AC-02 和 001/AC-05，并补测匿名访客仍无权访问。不要直接把客服从公开权限改成内部权限。
