package io.llmmatrix.mcp.weather;

import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.DATE_OUT_OF_RANGE;
import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.INVALID_ARGUMENTS;
import static io.llmmatrix.mcp.weather.WeatherFailure.Reason.WEATHER_UNAVAILABLE;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

final class WeatherService {

    interface Provider {
        Map<String, Object> weather(String city, String date, LocalDate explicitDate, Clock clock);
    }

    private final Provider client;
    private final Clock clock;

    WeatherService(Provider client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    Map<String, Object> getWeather(Map<String, Object> arguments) {
        if (arguments == null || arguments.keySet().stream().anyMatch(
                key -> !"city".equals(key) && !"date".equals(key))) {
            throw new WeatherFailure(INVALID_ARGUMENTS);
        }
        String city = argument(arguments.get("city"), 80);
        String date = arguments.containsKey("date") ? argument(arguments.get("date"), 18) : "now";
        LocalDate explicitDate = switch (date) {
            case "now", "today", "tomorrow", "day_after_tomorrow" -> null;
            default -> parseDate(date);
        };

        try {
            return client.weather(city, date, explicitDate, clock);
        } catch (DateTimeException ex) {
            throw new WeatherFailure(WEATHER_UNAVAILABLE);
        }
    }

    static LocalDate target(Clock clock, ZoneId zone, String date, LocalDate explicitDate) {
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate target = switch (date) {
            case "today" -> today;
            case "tomorrow" -> today.plusDays(1);
            case "day_after_tomorrow" -> today.plusDays(2);
            default -> explicitDate;
        };

        if (target.isBefore(today) || target.isAfter(today.plusDays(2))) {
            throw new WeatherFailure(DATE_OUT_OF_RANGE);
        }
        return target;
    }

    private static String argument(Object value, int maxLength) {
        if (value instanceof String text && text.length() <= maxLength
                && !text.isBlank() && text.chars().noneMatch(Character::isISOControl)) {
            return text.strip();
        }
        throw new WeatherFailure(INVALID_ARGUMENTS);
    }

    private static LocalDate parseDate(String date) {
        if (date.length() != 10) {
            throw new WeatherFailure(INVALID_ARGUMENTS);
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeException ex) {
            throw new WeatherFailure(INVALID_ARGUMENTS);
        }
    }
}
