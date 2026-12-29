# 003 · 会话与存储边界

[需求](spec.md) · [客服接口](../../../contracts/openapi/agent.yaml) · [浏览器存储实现](../../../llm-matrix-agent-frontend/src/views/chat/history.ts)

```mermaid
flowchart TB
  U["① 匿名访客 · 刷新、切换、删除"]
  F["② Vue 客服页 · 工作台与同源嵌入页"]
  S["③ Agent 服务 · 访客初始化与 SSE"]
  B["④ 浏览器 localStorage · 历史快照"]
  M["④ 服务端 SessionStore · 临时上下文"]
  U --> F
  F -->|"初始化访客 / 提交追问"| S
  F -->|"按访客与客服分区"| B
  S -->|"访客与客服双重校验"| M
```

## 三种 ID 各管什么

| 字段 | 位置 | 用途 |
|---|---|---|
| matrix_visitor | HttpOnly Cookie，路径 /api/support | 后端首次分配随机 UUID，SameSite=Lax，HTTPS 使用 Secure。初始化续期 30 天 |
| visitorId | POST /api/support/visitor 返回 | 从 Cookie ID 派生的公开 UUID，隔离本地存储，不用作凭据 |
| sessionId | SSE done 和追问请求 | 一次会话的后端上下文 ID，仍须校验 Cookie 和 Agent。空闲 30 分钟、容量淘汰或服务重启后可能失效 |

## 快照数据与生命周期

浏览器按 `matrix.history.v1.<visitorId>.<agent>.thread.<id>` 保存，每段有独立本地 UUID、updated 毫秒时间、session 和 turns（question、answer 含引用、progress）。current 保存选中记录，agent 保存工作台客服。新建时只取消选中。无数据库迁移，不给模型回放旧消息。

- 挂载前调用访客接口，支持 Web Locks 时串行初始化，避免多个页面同时首访换号。初始化失败时仅提供本页对话。换号清理旧分区。
- 收到 done 后保存，跳过受限、暂不可用、断流和未完成的轮次。每位访客每个客服最多 20 段，每段最近 50 轮，最后更新 30 天后读取时清理。浏览器配额不足或检测到其他页面修改时提示未同步。
- 刷新读取本地快照。后端返回 404 时移除失效的 sessionId，保留历史，用户重新发送时从新上下文开始。历史记录反映当时结果，后续文档下架无法撤回已显示内容。
- localStorage 是同源明文存储，适合当前公开客服，不适合机密问答。清理站点数据将丢失历史。各标签页不做实时同步。
