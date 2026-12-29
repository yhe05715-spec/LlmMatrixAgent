# 019 小样本专项方案与结果

`tests/e2e/eval019.py` 对 Java 和 dsh 使用相同四题，天气澄清后在各自会话只发送“深圳。”。选择度量为进度中模型提出的工具序列；dispatch 来自中台真实执行日志；passed 为完成、路径、工具成功和规则校验的组合结果。评分按结构化字段和已知事实规则检查，不是自由语义评审。

## 命令

```bash
# 首轮每端四题，共八次真实模型请求
python -B tests/e2e/eval019.py --live

# 免费查看首轮脱敏报告
python -B tests/e2e/eval019.py --report

# 天气修复复测每端两题，另存报告
python -B tests/e2e/eval019.py --live --weather-only

# 免费查看独立天气复测报告
python -B tests/e2e/eval019.py --report --weather-only
```

首轮研究否定句评分规则后只离线重判已有合成报告，原始评分留在 `.local/eval019.original.json`。首轮文件 `.local/eval019.json` 保留并仍因 Java 天气澄清失败而以状态 1 退出。修复后的两题/Runtime 天气复测写 `.local/eval019-weather.json`，不合并覆盖首轮。

报告只保留布尔校验、工具名、Trace、数值和少量分类字段。HTTP 地址只在运行时检查，不写入文件。Token 用量为真实字段汇总，未知值标缺失，不按 token 估算费用。首轮研究检查官方 HTTPS 文档、3.11、`loads` 与不可写入 TOML。小样本只用于暴露工具策略/执行问题，不做 Runtime 胜负结论。
