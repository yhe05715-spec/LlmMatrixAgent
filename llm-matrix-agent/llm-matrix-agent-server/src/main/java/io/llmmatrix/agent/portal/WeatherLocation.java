package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.JsonNode;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Require textual evidence for each proposed place before dispatching a weather request. */
final class WeatherLocation {
    private WeatherLocation() {}
    private static final Set<String> UNKNOWN = Set.of("当地","本地","这里","当前位置","当前城市","我的位置",
            "所在地","所在城市","所在地区","城市","附近","local","here","current location","my location");

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }

    static boolean supported(JsonNode messages, JsonNode arguments) {
        var city = arguments.path("city");
        if (!city.isTextual() || city.textValue().length() > 80) return false;
        String[] parts = normalize(city.textValue()).split(",",-1);
        for (String part : parts) {
            String name = part.strip();
            if (name.length() > 2 && name.endsWith("市")) name = name.substring(0,name.length()-1);
            if (name.length() < 2 || UNKNOWN.contains(name)) return false;
            Pattern pattern = Pattern.compile("(?<![a-z0-9])"+Pattern.quote(name)+"(?![a-z0-9])");
            boolean found = false;
            for (var message : messages) {
                if (!"user".equals(message.path("role").asText())) continue;
                if (pattern.matcher(normalize(message.path("content").asText())).find()) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }
}
