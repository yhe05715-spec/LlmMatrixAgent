# 本地知识生命周期冒烟

使用 Python 3.10 或以上版本。在无生效文档的隔离库启动中台和客服，开启中台的 `MATRIX_ALLOW_SAMPLES=true`。让中台、客服和冒烟脚本使用同一个公开应用密钥。脚本默认从环境变量 `PLATFORM_API_KEY` 读取，可用 `--app-key-env` 指定变量名。无需把密钥填入命令、源文件或验收记录。

```powershell
python -B tests/e2e/smoke.py --run-kind real
```

运行会创建唯一的合成 Markdown，依次验证空库拒答、非法上传和跨源写入拦截、应用鉴权和管理接口隔离、入库发布、幂等上传、三路试检索、访客会话隔离、可引用回答、失败更新重试和旧版保留、成功更新、旧版引用失效、下架后新旧会话拒答及显式重新导入。脚本退出前将合成文档下架，测试任务记录仍保留。

失败重试用超长围栏代码块触发可重复的解析错误。它验证重试能执行并维持旧版，模型进程中断后的成功重试需要另行演练。

## 模拟公开生成

在一个终端启动模型替身，保留真实 Ollama 向量化和隔离测试库。替身仅监听本机地址。

```powershell
python -B tests/e2e/mock_chat_provider.py --port 8099
```

在启动中台的终端设置以下配置，再用项目启动命令启动中台。

```powershell
$env:DEEPSEEK_BASE_URL = 'http://127.0.0.1:8099'
$env:DEEPSEEK_API_KEY = 'synthetic-provider-key'
```

中台和客服就绪后运行冒烟。需要采集模拟评测时，将评测命令的 `--run-kind` 设为 `mock`，模型名记录为本地替身。

```powershell
python -B tests/e2e/smoke.py --run-kind mock
```

替身从本轮检索证据中回显第一条片段及其序号，用于验证 HTTP 调用、证据传递和引用绑定。语料中的 URL 在回显时省略，引用链接仍来自客服已经核验的来源。该运行可以验证流程，真实生成质量仍需使用真实模型采集并人工评分。 [质量评测](../../evals/README.md)
