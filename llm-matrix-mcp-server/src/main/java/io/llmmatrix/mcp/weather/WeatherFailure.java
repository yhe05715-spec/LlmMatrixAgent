package io.llmmatrix.mcp.weather;

final class WeatherFailure extends RuntimeException {

    enum Reason {
        INVALID_ARGUMENTS("请提供城市名称，日期可用 now、today、tomorrow、day_after_tomorrow 或 YYYY-MM-DD。"),
        DATE_OUT_OF_RANGE("三日预报支持城市当地日期的今天、明天和后天。"),
        CITY_NOT_FOUND("未找到城市，请检查城市名称或补充地区名称。"),
        WEATHER_NOT_CONFIGURED("天气服务尚未配置。"),
        WEATHER_UNAVAILABLE("暂时无法获取天气数据，请稍后重试。");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    WeatherFailure(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    Reason reason() {
        return reason;
    }
}
