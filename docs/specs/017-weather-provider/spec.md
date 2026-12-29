# 017 · 本地 Open-Meteo 天气验收

## 目标

保留天气 MCP 的默认 QWeather 供应商，并增加显式的 Open-Meteo 本地开发验收路径，让没有 QWeather 凭据时仍能验证真实天气查询。

## 范围与约束

- MCP 进程环境变量 `WEATHER_PROVIDER` 默认 `qweather`。仅明确设为 `open-meteo` 才启用 Open-Meteo，未识别值启动失败。
- Open-Meteo 仅用于本机非商用开发和验收，不作为生产默认或商业用途配置。
- 复用既有 `get_weather(city,date)` MCP 工具。公开地理编码将城市名解析为候选地点和坐标，再使用坐标查询 Open-Meteo 当前天气与未来三天预报。结果日期按城市当地时区计算。
- 城市存在歧义时明确要求补充地区，不静默猜测。
- GeoNames 与 Open-Meteo 按其要求在天气结果/界面提供来源署名和可访问来源链接。
- 任一地理编码、预报、解析或配置失败时明确返回错误，不回退到 QWeather、不输出模拟天气。

## 实施补充

- 地理编码最多检查前 10 个候选，优先选择城市级行政驻地。同级候选仍有歧义时返回 `CITY_AMBIGUOUS`，要求补充“城市,地区”，这属于正常业务结果，不是工具协议异常。
- 当前条件及未来三天按城市当地时间展示。当前 Open-Meteo 条件是模型估算的全天条件，不区分白天与夜间。
- 来源署名包含 open-meteo.com 与 geonames.org，并标注 CC BY 4.0。

## 验收条件

1. 不配置 QWeather 凭据并显式选择 Open-Meteo 时，真实城市查询返回实时条件和按当地时间计算的三天预报。
2. 默认配置仍选择 QWeather；QWeather 缺密钥或请求失败时不会自动访问 Open-Meteo。
3. Open-Meteo 地理编码失败、重名城市、无效日期、预报服务失败和未知供应商都明确失败，不伪造或静默切换。
4. 结果附 GeoNames 与 Open-Meteo 署名及来源链接，部署和商用边界清晰。
5. MCP `get_weather` 工具名称和调用协议保持兼容，天气供应商模式仅由 MCP 进程显式配置。
