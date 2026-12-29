# 017 专项验收记录

## 测试结果

- `WeatherProvider017Test`：7/7 通过。测试夹具覆盖同名城市、过期天气、上游失败、默认 QWeather 无凭据及未知 provider。
- `python -X utf8 -B tests/e2e/weather017.py`：MCP 真实深圳天气查询通过，覆盖当前天气、当地今天/明天/后天（2026-12-29 至 2026-12-31）、`深圳,广东` 和非法日期。
- `python -X utf8 -B tests/e2e/weather017.py --agent`：Java、dsh 各两轮，共四次真实付费提问。回答高低温与结构化工具结果一致，Edge 天气卡片日期和署名正确，`get_weather` 两阶段通信成功。
- 本次记录使用 Java trace `ea00e6f5-8061-40d7-9889-8c99ec18291a` 和 dsh trace `f4c5adc7-14fc-42ea-a6d1-0628b0cd6cbc`。
- Agent 前端 `npm.cmd run build` 通过。

## 行为边界

- Open-Meteo 地理编码最多检查前 10 个候选并优先选择城市级行政驻地。同级候选仍有歧义返回业务结果 `CITY_AMBIGUOUS`，要求补充“城市,地区”，不是 MCP 工具异常。
- 署名来源为 open-meteo.com 和 geonames.org，注明 CC BY 4.0。
- 当前天气是模型估算的全天条件，不区分白天和夜间。
- 本次只验证本地非商用 Open-Meteo 路径，没有验证 QWeather 真实凭据或生产环境。
