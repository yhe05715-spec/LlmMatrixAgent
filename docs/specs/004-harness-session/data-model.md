# 004 · Flyway V4 数据字典

[迁移 SQL](../../../llm-matrix-platform/component-dep/llm-matrix-platform-core/src/main/resources/db/migration/V4__harness.sql) · [技术方案](plan.md)

```mermaid
erDiagram
  harness_thread o|--o{ harness_run : contains
  harness_thread {
    uuid id PK
    uuid owner_key
    text app
    bigint revision
    jsonb memory
    timestamptz updated_at
  }
  harness_run {
    uuid run_id PK
    uuid owner_key
    text app
    uuid turn_id
    uuid thread_id FK
    text request_hash
    text trace_id
    text state
    bigint revision
    jsonb payload
    timestamptz started_at
    timestamptz deadline
    timestamptz finished_at
  }
```

| 表 | 字段 | 含义 |
|---|---|---|
| 两表 | owner_key、app | 客服服务派生的访客分区、鉴权应用代码，不存 Cookie |
| thread | id、revision | 对外 sessionId；已提交轮次版本，初始 0 |
| thread | memory、updated_at | slots 的 value 与 source、pending、预算和轮次信息；活动时间 |
| run | run_id、turn_id、thread_id | 服务端尝试 ID、客户端提交 ID、会话外键。删除后外键置空 |
| run | request_hash、trace_id | 会话、版本及问题组合指纹；跨服务追踪号 |
| run | state、revision | RUNNING / COMPLETED / FAILED / CANCELLED / INTERRUPTED；提交时分配版本 |
| run | payload | 仅提交后写入 turnId、question、answer（含引用）、progress。超限或删除后置空 |
| run | started_at、deadline、finished_at | 启动、截止、结束时间，运行中结束时间为空 |

唯一性约束覆盖访客应用下的发送标识、同会话的提交版本及单条在途执行。列表按访客和时间读取。数据库仅由中台访问。
