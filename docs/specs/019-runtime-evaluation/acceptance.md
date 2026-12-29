# 019 小样本专项验收记录

## 首轮八次调用

- `python -B tests/e2e/eval019.py --live`：Java 和 dsh 各四题交替执行。两端均收到完成事件 4/4，任务是否通过另计。
- 首轮 Java 在没有城市的天气问题上误选 `get_weather`，自行查询北京并展示真实北京预报，没有先询问地点，因此未完成澄清任务。首轮经 offline regrade 后 Java selection 3/4、dispatch 3/4、passed 3/4，工具记录 6/6 成功；dsh selection/dispatch/passed 均 4/4，工具记录 4/4 成功。
- 初轮 `tomllib` 评分漏识别英文否定引文。评分规则修正后使用已存合成样本离线重判，原始评分保存在 `.local/eval019.original.json`。不重新调用模型、不覆盖或拼接后续天气复测。
- 首轮重判汇总 token：Java input/output 13,940/1,208，已完成请求中位时延 2,653.5 ms；dsh 10,348/1,061，中位时延 2,122.0 ms。时延为端到端请求耗时。未据此计算费用或判断谁更优。
- `python -B tests/e2e/eval019.py --report` 免费读取首轮脱敏文件，保留 Java 失败并以退出码 1 结束，符合预期。

## 天气规则修复后的独立复测

- 缺城市问题说明天气日期为明天；同会话后续问题只补“深圳。”。
- 修复为通用 `GeneralController` 在调用天气工具前，用用户历史文本做 `WeatherLocation` 字面城市核验。别名或仅图片中出现的位置会继续追问，不保证地理语义消歧。三项 Java 专测通过。
- `python -B tests/e2e/eval019.py --live --weather-only` 单独发出四次真实请求，结果写 `.local/eval019-weather.json`。
- `python -B tests/e2e/eval019.py --report --weather-only` 免费读取独立天气复测，退出码 0。Java completion/selection/dispatch/passed 2/2，工具成功 1/1，input/output 2,188/142，中位时延 1,223.5 ms。dsh completion 2/2、selection 1/2、dispatch/passed 2/2，工具成功 1/1，input/output 2,774/243，中位时延 2,765.5 ms。
- dsh 在无城市澄清题仍提出过一次 `get_weather`，天气位置前置校验在调用平台前拦截并继续追问，因此未执行工具；后续深圳续问实际执行工具并通过。selection 统计模型提议，dispatch 统计平台执行，passed 统计预设任务规则，三者不可混为一项。

## 研究核验、脱敏与范围

研究题在 live 阶段检查 `https://docs.python.org/3.11/library/tomllib.html` 的 HTTPS 官方引用、Python 3.11 版本事实、`loads` 用法和不支持写入 TOML。报告只存校验布尔值，不存来源 URL 或正文。

- 评测汇总文件只含 case/runtime 分类、布尔检查、工具名/状态、Trace ID 和数值，不含引用 URL、正文、原始提问、Cookie 或私有工具参数。
- `python -B tests/e2e/test_eval019.py`：5 个离线评分器单测通过，覆盖缺 token、官方引用、天气失败与多轮版本、提议/拦截、工具顺序。
- 以上只运行 019 评测及其离线评分器，不运行其他迭代用例。小样本不作 Runtime 质量排名，不按 token 虚构费用。
