package io.llmmatrix.mcp.weather;

import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.CITY_NOT_FOUND;
import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.WEATHER_NOT_CONFIGURED;
import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.WEATHER_UNAVAILABLE;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.net.URI;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class QWeatherClient implements WeatherService.Provider {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern API_HOST = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+qweatherapi\\.com");
    private static final int MAX_RESPONSE_BYTES = 128 * 1024;

    private final RestClient client;
    private final String apiKey;

    QWeatherClient(RestClient.Builder builder, String host, String apiKey) {
        String normalizedHost = host.strip().toLowerCase(Locale.ROOT);
        this.apiKey = apiKey.strip();
        this.client = normalizedHost.length() <= 253 && API_HOST.matcher(normalizedHost).matches()
                && validHeaderValue(this.apiKey)
                ? builder.baseUrl("https://" + normalizedHost).build()
                : null;
    }

    JsonNode lookup(String city) {
        JsonNode response = get("/geo/v2/city/lookup", city, true);
        JsonNode locations = response.path("location");
        if (locations.isArray() && locations.isEmpty()) {
            throw new WeatherFailure(CITY_NOT_FOUND);
        }
        if (!locations.isArray()) {
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        }
        return locations.get(0);
    }

    JsonNode current(String locationId) {
        return get("/v7/weather/now", locationId, false);
    }

    JsonNode forecast(String locationId) {
        return get("/v7/weather/3d", locationId, false);
    }

    private JsonNode get(String path, String location, boolean lookup) {
        if (client == null) {
            throw new WeatherFailure(WEATHER_NOT_CONFIGURED);
        }
        try {
            return client.get()
                    .uri(builder -> {
                        builder.path(path).queryParam("location", "{location}").queryParam("lang", "zh");
                        if (lookup) {
                            builder.queryParam("number", 1);
                        } else {
                            builder.queryParam("unit", "m");
                        }
                        return builder.build(location);
                    })
                    .header("X-QW-Api-Key", apiKey)
                    .header(HttpHeaders.ACCEPT_ENCODING, "gzip")
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange((request, response) -> {
                        if (lookup && response.getStatusCode().value() == 404) {
                            throw new WeatherFailure(CITY_NOT_FOUND);
                        }
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new WeatherFailure(WEATHER_UNAVAILABLE);
                        }
                        try (InputStream body = response.getBody();
                             InputStream decoded = "gzip".equalsIgnoreCase(
                                     response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING))
                                     ? new GZIPInputStream(body) : body) {
                            byte[] json = decoded.readNBytes(MAX_RESPONSE_BYTES + 1);
                            if (json.length > MAX_RESPONSE_BYTES) {
                                throw new WeatherFailure(WEATHER_UNAVAILABLE);
                            }
                            JsonNode result = JSON.readTree(json);
                            if (result == null || !result.isObject()) {
                                throw new WeatherFailure(WEATHER_UNAVAILABLE);
                            }
                            String code = result.path("code").asText();
                            if (lookup && "404".equals(code)) {
                                throw new WeatherFailure(CITY_NOT_FOUND);
                            }
                            if (!"200".equals(code)) {
                                throw new WeatherFailure(WEATHER_UNAVAILABLE);
                            }
                            return result;
                        }
                    });
        } catch (RestClientException ex) {
            // Provider responses and transport exceptions may include request metadata.
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        }
    }

    private static boolean validHeaderValue(String value) {
        return !value.isEmpty() && value.length() <= 256
                && value.chars().allMatch(character -> character > 32 && character < 127);
    }

    @Override
    public Map<String, Object> weather(String city, String date, LocalDate explicitDate, Clock clock) {
        JsonNode location = lookup(city);
        String locationId = field(location, "id");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("source", "QWeather");
        result.put("city", field(location, "name"));
        result.put("locationId", locationId);
        copyText(location, "adm1", result, "region");
        copyText(location, "adm2", result, "district");
        copyText(location, "country", result, "country");
        result.put("temperatureUnit", "C");

        if ("now".equals(date)) {
            JsonNode response = current(locationId);
            JsonNode now = response.path("now");
            OffsetDateTime observedAt;
            try {
                observedAt = OffsetDateTime.parse(field(now, "obsTime"));
            } catch (DateTimeException ex) {
                throw new WeatherFailure(WEATHER_UNAVAILABLE);
            }
            result.put("type", "current");
            result.put("observedAt", observedAt.toString());
            result.put("date", observedAt.toLocalDate().toString());
            result.put("condition", field(now, "text"));
            result.put("temperature", number(now, "temp"));
            copyText(now, "windDir", result, "windDirection");
            copySourceUrl(response, result);
            return result;
        }

        LocalDate target = WeatherService.target(clock, ZoneId.of(field(location, "tz")), date, explicitDate);
        JsonNode response = forecast(locationId);
        JsonNode daily = response.path("daily");
        if (daily.isArray()) {
            for (JsonNode day : daily) {
                if (target.toString().equals(day.path("fxDate").asText())) {
                    result.put("type", "forecast");
                    result.put("date", target.toString());
                    result.put("conditionDay", field(day, "textDay"));
                    result.put("conditionNight", field(day, "textNight"));
                    result.put("temperatureMax", number(day, "tempMax"));
                    result.put("temperatureMin", number(day, "tempMin"));
                    copyText(day, "windDirDay", result, "windDirectionDay");
                    copySourceUrl(response, result);
                    return result;
                }
            }
        }
        throw new WeatherFailure(WEATHER_UNAVAILABLE);
    }

    private static String field(JsonNode node, String name) {
        JsonNode value = node.path(name);
        if (value.isTextual() && !value.textValue().isBlank()) {
            return value.textValue();
        }
        throw new WeatherFailure(WEATHER_UNAVAILABLE);
    }

    private static int number(JsonNode node, String name) {
        try {
            return Integer.parseInt(field(node, name));
        } catch (NumberFormatException ex) {
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        }
    }

    private static void copyText(JsonNode node, String name, Map<String, Object> result, String key) {
        JsonNode value = node.path(name);
        if (value.isTextual() && !value.textValue().isBlank()) {
            result.put(key, value.textValue());
        }
    }

    private static void copySourceUrl(JsonNode response, Map<String, Object> result) {
        String url = response.path("fxLink").asText();
        try {
            URI uri = URI.create(url);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null && uri.getPort() == -1
                    && ("qweather.com".equalsIgnoreCase(uri.getHost())
                    || "www.qweather.com".equalsIgnoreCase(uri.getHost()))) {
                result.put("sourceUrl", url);
            }
        } catch (IllegalArgumentException ignored) {
            // Optional provider link.
        }
    }
}
