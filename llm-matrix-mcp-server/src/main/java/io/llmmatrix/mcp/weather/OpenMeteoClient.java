package io.llmmatrix.mcp.weather;

import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.CITY_NOT_FOUND;
import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.WEATHER_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class OpenMeteoClient implements WeatherService.Provider {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LOOKUP = "https://geocoding-api.open-meteo.com/v1/search?name={city}&count=10&language=zh";
    private static final String FORECAST = "https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}"
            + "&timezone={zone}&forecast_days=3&current=temperature_2m,weather_code"
            + "&daily=temperature_2m_max,temperature_2m_min,weather_code";
    private final RestClient http;

    OpenMeteoClient(RestClient http) {
        this.http = http;
    }

    @Override
    public Map<String, Object> weather(String city, String date, LocalDate explicitDate, Clock clock) {
        String[] parts = city.split("[,，]", 2);
        String name = parts[0].strip();
        if (name.endsWith("市") && name.length() > 2) name = name.substring(0,name.length()-1);
        if (name.isBlank()) throw new WeatherFailure(CITY_NOT_FOUND);
        var locations = get(LOOKUP, name).path("results");
        var candidates = new java.util.ArrayList<JsonNode>();
        for (var entry : locations) {
            if (parts.length == 2 && !matchesRegion(entry,parts[1].strip())) continue;
            candidates.add(entry);
        }
        if (candidates.isEmpty()) throw new WeatherFailure(CITY_NOT_FOUND);
        var exact = candidates.stream().filter(n -> n.path("name").asText().equalsIgnoreCase(parts[0].strip().replaceFirst("市$",""))).toList();
        var matches = exact.isEmpty() ? candidates : exact;
        var cities = matches.stream().filter(n -> n.path("feature_code").asText().matches("PPL(A[1-5]?|C)")).toList();
        var best = cities.isEmpty() ? matches : cities;
        if (best.size() > 1) {
            // A successful lookup with multiple cities needs another user turn, not a model guess.
            return Map.of("error","存在多个同名城市。请用户提供城市及省或国家，格式为 城市,地区，不要猜测。",
                    "code","CITY_AMBIGUOUS","geocodingSource","GeoNames","geocodingUrl","https://www.geonames.org/");
        }
        var location = best.getFirst();
        if (!location.path("id").isIntegralNumber() || location.path("id").asLong() <= 0) throw new WeatherFailure(WEATHER_UNAVAILABLE);
        var zone = ZoneId.of(text(location.path("timezone")));
        var target = "now".equals(date) ? null : WeatherService.target(clock, zone, date, explicitDate);
        var data = get(FORECAST, number(location.path("latitude"),90), number(location.path("longitude"),180), zone.getId());
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("city", text(location.path("name")));
        result.put("locationId", Long.toString(location.path("id").asLong()));
        result.put("source", "Open-Meteo");
        result.put("sourceUrl", "https://open-meteo.com/");
        result.put("geocodingSource", "GeoNames");
        result.put("geocodingUrl", "https://www.geonames.org/");
        result.put("temperatureUnit", "C");
        if (location.hasNonNull("admin1")) result.put("region", text(location.path("admin1")));
        if (location.hasNonNull("country")) result.put("country", text(location.path("country")));
        if (target == null) {
            var current = data.path("current");
            var time = LocalDateTime.parse(text(current.path("time"))).atZone(zone);
            if (Duration.between(time.toInstant(),clock.instant()).abs().compareTo(Duration.ofHours(1)) > 0)
                throw new WeatherFailure(WEATHER_UNAVAILABLE);
            result.put("type","current");
            result.put("observedAt",time.toOffsetDateTime().toString());
            result.put("date",time.toLocalDate().toString());
            result.put("temperature",number(current.path("temperature_2m"),100));
            result.put("condition",condition(current.path("weather_code")));
            return result;
        }
        var daily = data.path("daily");
        for (int i=0; i<3; i++) {
            if (!target.toString().equals(daily.path("time").path(i).asText())) continue;
            double min = number(daily.path("temperature_2m_min").path(i),100);
            double max = number(daily.path("temperature_2m_max").path(i),100);
            if (min > max) throw new WeatherFailure(WEATHER_UNAVAILABLE);
            result.put("type","forecast");
            result.put("date",target.toString());
            result.put("temperatureMin",min);
            result.put("temperatureMax",max);
            result.put("condition",condition(daily.path("weather_code").path(i)));
            return result;
        }
        throw new WeatherFailure(WEATHER_UNAVAILABLE);
    }

    private static boolean matchesRegion(JsonNode entry, String region) {
        if (region.isBlank()) return false;
        for (String key : java.util.List.of("admin1","country","country_code")) {
            String actual = entry.path(key).asText();
            if (actual.equalsIgnoreCase(region) || actual.replaceFirst("省$","").equals(region.replaceFirst("省$","")))
                return true;
        }
        return false;
    }

    private JsonNode get(String url, Object... params) {
        try {
            return http.get().uri(url,params).exchange((request,response) -> {
                if (!response.getStatusCode().is2xxSuccessful()) throw new WeatherFailure(WEATHER_UNAVAILABLE);
                byte[] body = response.getBody().readNBytes(65537);
                if (body.length > 65536) throw new WeatherFailure(WEATHER_UNAVAILABLE);
                JsonNode value = JSON.readTree(body);
                if (value == null || !value.isObject() || value.path("error").asBoolean())
                    throw new WeatherFailure(WEATHER_UNAVAILABLE);
                return value;
            });
        } catch (RestClientException e) {
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        }
    }

    private static String text(JsonNode n) {
        if (!n.isTextual() || n.asText().isBlank()) throw new WeatherFailure(WEATHER_UNAVAILABLE);
        return n.asText();
    }

    private static double number(JsonNode n, int limit) {
        if (!n.isNumber() || !Double.isFinite(n.doubleValue()) || Math.abs(n.doubleValue()) > limit)
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        return n.doubleValue();
    }

    // Open-Meteo WMO weather interpretation codes.
    private static String condition(JsonNode code) {
        if (!code.isIntegralNumber() || !code.canConvertToInt()) throw new WeatherFailure(WEATHER_UNAVAILABLE);
        return switch (code.intValue()) {
            case 0 -> "晴";
            case 1 -> "大部晴朗";
            case 2 -> "多云";
            case 3 -> "阴";
            case 45,48 -> "雾";
            case 51,53,55 -> "毛毛雨";
            case 56,57,66,67 -> "冻雨";
            case 61 -> "小雨";
            case 63 -> "中雨";
            case 65 -> "大雨";
            case 71,73,75,77 -> "降雪";
            case 80,81,82 -> "阵雨";
            case 85,86 -> "阵雪";
            case 95 -> "雷暴";
            case 96,99 -> "雷暴伴冰雹";
            default -> throw new WeatherFailure(WEATHER_UNAVAILABLE);
        };
    }
}
