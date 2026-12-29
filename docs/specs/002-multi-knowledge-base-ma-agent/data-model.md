# 002 · 库与应用的数据模型（Flyway V3）

[现行字段字典](../../architecture/data-model.md) · [方案](plan.md)

```mermaid
erDiagram
  ai_application ||--o{ application_knowledge_base : binds
  knowledge_base ||--o{ application_knowledge_base : grants
  knowledge_base ||--o{ knowledge_document : owns
  knowledge_document ||--o{ knowledge_document_version : versions
  knowledge_document_version ||--o{ knowledge_chunk : contains
```

| 表 | 字段 | PostgreSQL 类型 | 约束和用途 |
|---|---|---|---|
| knowledge_base 增量 | name / description | text / text | 名称 1–80，说明最多 500，默认空串 |
| 同上 | status | text | ENABLED、DISABLED、ARCHIVED，默认启用 |
| 同上 | revision / updated_at | bigint / timestamptz | 初值 1，每次编辑递增，记录变更时间 |
| ai_application 新建 | id / tenant_key / code | uuid / text / text | 主键，租户内编码唯一，密钥在外部配置 |
| 同上 | name / enabled | text / boolean | 展示名、启用开关 |
| 同上 | revision / updated_at | bigint / timestamptz | 绑定集合乐观锁，初值 1 |
| application_knowledge_base 新建 | tenant_key / application_id / base_id | text / uuid / uuid | 联合主键，双侧复合外键确保同租户 |
| 同上 | created_at | timestamptz | 默认 now() |

以上字段均非空。两主表补 UNIQUE(tenant_key,id)，关联表加 (tenant_key,base_id,application_id) 反向索引。保留库编码、PUBLIC 和原 embedding_profile。库编码不可变。沿用文档 (base_id,canonical_url,platform,applies_to) 唯一键，网页使用 ALL/ALL。片段经版本和文档追溯库，不复制权限。

迁移先回填现有名称和启用状态，创建 local 下 jpush-support、engagelab-ma，前者仅绑定原 jpush-public，后者空绑定。保留文档 ID、活动版本和向量。新 MA 库由管理员建。切换绑定在事务内比较 revision、锁定目标库、校验后整体替换并审计，冲突返回 409。

启用 ↔ 停用，停用 → 归档，归档 → 停用。停用保留关系，重新启用前提示恢复范围。归档须先解绑且无执行中任务。下架文档不随库恢复自动发布。

## 操作审计扩展

| operation_audit_log 字段 | 类型 | 约束 |
|---|---|---|
| document_id | uuid | 改为可空，原有文档外键保留 |
| base_id | uuid | 可空，引用 knowledge_base.id |
| application_id | uuid | 可空，引用 ai_application.id |
| details | jsonb | 非空，默认空对象，记录状态、修订号或绑定变更 |

三种操作对象必须且只能指定一种。version_id 非空时必须有文档。管理操作沿用 LOCAL_ADMIN，创建、编辑和替换绑定分别使用 CREATE_BASE、EDIT_BASE、REPLACE_BINDINGS。
