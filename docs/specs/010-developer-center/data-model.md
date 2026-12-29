# 010 · 诊断数据模型增量

## knowledge_ingestion_stage

| 字段 | PostgreSQL 类型 | 含义 |
| --- | --- | --- |
| id | bigint identity | 事件主键，同一任务按 id 排序 |
| job_id | uuid | 关联 knowledge_ingestion_job.id，删除任务时随任务清理 |
| status | text | 任务进入的状态 |
| error_code | text | 转换时的错误码，可为空 |
| recorded_at | timestamp with time zone | 数据库记录状态的时间 |

触发器仅在插入任务或变更状态时写入。事务回滚会撤销对应阶段事件。旧任务的阶段历史无法从当前状态重建。

## harness_run.payload 诊断快照

新提交的记录增加私有 `diagnosticMemory`，包含提交前后 `slots` 与 `pending`。中台按字段和值的白名单返回槽位，以及可解析的来源轮次。访客会话接口会移除该字段。已有轮次的清理和删除机制同时清理诊断快照。
