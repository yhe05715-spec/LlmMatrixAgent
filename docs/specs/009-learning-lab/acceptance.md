# 009 · 验收记录

| 验收项 | 结果 | 证据 |
| --- | --- | --- |
| 数据模型 | 通过 | 只读查询本地 test 库得到 11 张业务表和 1 张 Flyway 表，页面验证 vector(1024)、字段搜索和外键跳转 |
| MA 问答 | 通过 | 离线切换修复前后。导入两个实际关联号，修复前可见 INSUFFICIENT_EVIDENCE 和 5 个执行阶段。修复后模型日志可见 QUERY_EMBEDDING 和 PUBLIC_CHAT |
| Markdown 入库 | 通过 | 切换成功和失败链路。导入实际成功任务，确认已发布版本有 15 个切片，向量维度为 1024 |
| 快照与页面 | 通过 | 匹配不到的编号显示空态，错误文件提示，390 px 视口没有页面横向溢出，Java 源码链接均指向现存文件 |

执行 `python tests/e2e/learning009.py` 可重跑离线交互验证。附加 `--snapshot-dir .local/learning009` 可验证本机导出的 trace.json、before.json、job.json 和 missing.json。本轮使用已有真实历史记录进行读验证。更细粒度的入库状态历史和逐节点 Prompt 观察未纳入本轮。

[学习台](../../learning/index.html) · [练习指南](../../learning/guide.md)
