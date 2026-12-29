# 012 · 应用凭证数据

| 字段 | PostgreSQL 类型 | 用途 |
| --- | --- | --- |
| id | uuid | 凭证公开标识，用于查找校验记录 |
| application_id | uuid | 关联 ai_application.id |
| label | text | 管理台展示的凭证用途 |
| secret_digest | bytea | 32 字节 SHA-256 校验摘要，接口、调试预览和审计不返回该值 |
| created_at | timestamptz | 签发时间 |
| revoked_at | timestamptz | 撤销时间，空值表示未撤销 |

每把凭证有独立的 256 位随机秘密。鉴权读取主键和启用应用，在服务端进行固定时间摘要比较。轮换处理在同一个事务内撤销旧凭证、生成新凭证和写审计。停用应用时保留凭证状态，启用恢复未撤销的凭证。禁用应用或凭证状态不修改知识库本身。
