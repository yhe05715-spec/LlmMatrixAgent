# 极光推送 RAG 质量评测

语料是对 Push REST API v3 公开接口事实的原创中文说明。字段语义、枚举、上限、HTTP 状态与错误码已逐项对照极光文档。归档只包含原创 Markdown、公开接口标识和可核对的事实。`example.invalid` 标明本地评测资料的来源标识，页面不会实际托管在这个域名上。 [极光 Push REST API v3](https://docs.jiguang.cn/jpush/server/push/rest_api_v3_push)

## 运行前准备

使用 Python 3.10 或以上版本，启动隔离的 PostgreSQL 知识库、中台、客服和实际验证需要的模型。为中台设置 `MATRIX_ALLOW_SAMPLES=true`，让它接收预留域名下的原创语料。默认中台管理地址为 `http://127.0.0.1:8082`，客服地址为 `http://127.0.0.1:8081`。真实质量评测会调用配置的公开生成模型，请使用独立测试环境和明确获准外发的语料。

同一隔离库可重复运行评测。评测会逐份上传语料，等待自动发布，检查生效版本、原文和分块。库内有其他生效文档时评测会终止。运行结束后样例维持发布状态，可用管理台复核引用。下架样例后需要显式重新导入相同快照，再次运行评测。

## 冻结用例与采集

- `corpus/` 有 10 份文档。`corpus.json` 记录每份文档的来源和适用范围。每份只有一个一级标题，用作章节标签。
- `cases.json` 冻结 10 个语义改写、10 个技术标识符、5 个澄清和 5 个库外问题。可答题标有必需章节和关键事实。多轮题的客服请求保留同一 Cookie 和会话，试检索使用人工补全的独立查询，报告保留两套提问。
- `development-cases.json` 用于调试和调参。验收题的内容与冻结快照保持一致，否则要重新冻结并说明变更原因。`snapshot.lock.json` 对 Markdown、文档清单和验收用例做统一换行后的 SHA-256 校验。

在仓库根目录运行。把示例的 `WORKTREE`、模型和策略信息换成此次运行对应的实际配置。有提交时填提交号，`WORKTREE` 只用于本地尚未提交的试运行记录。

```powershell
python -B evals/evaluate.py validate
python -B evals/evaluate.py run --run-kind real --commit WORKTREE --embedding-model qwen3-embedding:0.6b --chat-model deepseek-flash --retrieval-policy RRF60-minSimilarity0.42 --output report.json
python -B evals/evaluate.py review-template --report report.json --output review.json
```

前三条命令分别检查快照、采集逐题证据和创建人工评审模板。报告包含版本、耗时、关联号、证据正文、排名、回答和引用。报告使用冻结的合成问题和资料。文件请保存在验收记录的 `evidence/` 目录中，或将采集结果移到该目录。命令默认拒绝覆盖已有输出。

## 人工评审及放行

在 `review.json` 填写评审人。逐题阅读问题、回复、标注事实、适用条件和引用原文，再把 `pass` 设为布尔值并填写 `notes`。可答题要核对事实、限制条件和每项结论的引用支持度。澄清题要确认追问具体，库外题要确认明确无依据，两类回答均不能猜测。将虚构参数、虚构错误码或错误出处记录在 `critical` 数组。单题失败可在 `notes` 标记归因，例如召回缺失、证据门槛、回答生成或引用绑定，并记录复测的报告文件。

```powershell
python -B evals/evaluate.py grade --report report.json --review review.json --output summary.json
```

混合 Top 5 需覆盖至少 18 个可答题的全部必需章节，每组至少 8 个。真实回答需至少 18 个正确且有引用支持，澄清与库外题分别需要 5/5。出现关键错误或无效引用时阻断，试检索接口或快照核验异常也会阻断。对照报告分别展示向量、标识符和混合检索命中。`grade` 返回 0 表示达到质量门槛，1 表示未达到，2 表示数据或命令错误。模拟运行使用 `--run-kind mock` 并在报告中保留该标记，只用于验证流程。
