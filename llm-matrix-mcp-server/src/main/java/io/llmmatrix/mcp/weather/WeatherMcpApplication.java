package io.llmmatrix.mcp.weather;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@SpringBootApplication
public class WeatherMcpApplication {

    public static void main(String[] args) {
        SpringApplication.run(WeatherMcpApplication.class, args);
    }

    @Bean
    WeatherService.Provider weatherProvider(
            @Value("${WEATHER_PROVIDER:qweather}") String provider,
            @Value("${QWEATHER_API_HOST:}") String host,
            @Value("${QWEATHER_API_KEY:}") String key) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(4));
        var builder = RestClient.builder().requestFactory(requestFactory);
        return switch (provider) {
            case "qweather" -> new QWeatherClient(builder, host, key);
            case "open-meteo" -> new OpenMeteoClient(builder.build());
            default -> throw new IllegalArgumentException("Unsupported WEATHER_PROVIDER");
        };
    }

    @Bean
    WeatherService weatherService(WeatherService.Provider client) {
        return new WeatherService(client, Clock.systemUTC());
    }

    @Bean
    FilterRegistrationBean<Filter> mcpOriginFilter(
            @Value("${spring.ai.mcp.server.streamable-http.mcp-endpoint}") String endpoint) {
        // This server accepts service-to-service MCP clients only.
        Filter filter = (request, response, chain) -> {
            if (((HttpServletRequest) request).getHeader("Origin") != null) {
                ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            chain.doFilter(request, response);
        };
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(endpoint);
        return registration;
    }
}
