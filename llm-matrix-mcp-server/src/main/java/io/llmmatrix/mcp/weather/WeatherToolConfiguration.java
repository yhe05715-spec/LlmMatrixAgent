package io.llmmatrix.mcp.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JsonSchema;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class WeatherToolConfiguration {

    @Bean
    List<SyncToolSpecification> weatherTools(WeatherService weather, ObjectMapper json) {
        JsonSchema input = new JsonSchema("object", Map.of(
                "city", Map.of(
                        "type", "string", "minLength", 1, "maxLength", 80,
                        "description", "City name. Include its region when needed to distinguish cities."),
                "date", Map.of(
                        "type", "string", "minLength", 1, "maxLength", 18, "default", "now",
                        "description", "Use now for current conditions, or today, tomorrow, day_after_tomorrow "
                                + "or YYYY-MM-DD for the three-day forecast. Dates are local to the city.")),
                List.of("city"), false, null, null);

        SyncToolSpecification getWeather = SyncToolSpecification.builder()
                .tool(Tool.builder()
                        .name("get_weather")
                        .description("Get current conditions or the daily forecast for a city. Use the returned source for attribution.")
                        .inputSchema(input)
                        .annotations(new ToolAnnotations("Weather", true, false, true, true, false))
                        .build())
                .callHandler((exchange, request) -> {
                    try {
                        return result(json, weather.getWeather(request.arguments()), false);
                    } catch (WeatherFailure failure) {
                        return result(json, Map.of(
                                "code", failure.reason().name(),
                                "message", failure.getMessage()), true);
                    }
                })
                .build();
        return List.of(getWeather);
    }

    private static CallToolResult result(ObjectMapper json, Map<String, Object> content, boolean error) {
        return CallToolResult.builder()
                .isError(error)
                .structuredContent(content)
                .addTextContent(json.valueToTree(content).toString())
                .build();
    }
}
