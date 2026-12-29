# 017 技术方案与本机操作

天气 MCP Server 内部选择数据源，Agent 与中台继续使用同一 `get_weather(city,date)` 工具及 MCP 协议。

```text
get_weather(city, date)
       ├─ WEATHER_PROVIDER 未设置 / qweather → 现有 QWeather 路径
       └─ WEATHER_PROVIDER=open-meteo
            → Open-Meteo 公共地理编码（最多十个候选）
            → 行政驻地优先，必要时返回 CITY_AMBIGUOUS
            → 坐标与城市时区请求预报
            → 当前条件和未来三天，本地日期、来源署名
```

Open-Meteo 仅用于本地非商用开发验收。供应商默认仍是 QWeather。只允许 `qweather` 和 `open-meteo`，未知值失败。未配置 QWeather 凭据时默认路径仍安全失败，不切换到 Open-Meteo。Open-Meteo 查询、地理编码、日期和解析失败也不回退、不伪造数据。

地理编码处理优先行政驻地，前十个结果仍有同级歧义时返回业务结果 `CITY_AMBIGUOUS` 并要求补充“城市,地区”。预报用经纬度和 Open-Meteo 返回的城市当地时区，覆盖当前天气以及当地今天、明天、后天。预报天气条件是模型估算的全天条件，不声称分别描述白天与夜间。

结果及天气卡片标注 `open-meteo.com`、`geonames.org`，注明 CC BY 4.0 并提供来源链接。`get_weather` 名称、工具参数与 MCP 调用保持兼容。

## 本机临时切换

在项目根目录的 PowerShell 7.4+ 中重启 MCP 进程并只对该进程启用 Open-Meteo：

```powershell
.\scripts\local.ps1 stop-mcp
$env:WEATHER_PROVIDER = 'open-meteo'
.\scripts\local.ps1 mcp
```

这不是永久启用，也不应把 Open-Meteo 设成云或生产环境配置。恢复默认时清除本 PowerShell 会话的覆盖值，再重启 MCP：

```powershell
Remove-Item Env:WEATHER_PROVIDER -ErrorAction SilentlyContinue
.\scripts\local.ps1 stop-mcp
.\scripts\local.ps1 mcp
```

专项验收命令和产生过的模型调用 trace 见 `acceptance.md`。带 `--agent` 的集成验收会发出真实模型请求并产生费用。Open-Meteo 测试只属于本地非商用验收，不代表 QWeather 凭据或生产配置通过。
