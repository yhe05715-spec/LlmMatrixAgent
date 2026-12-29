package io.llmmatrix.mcp.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = { WeatherMcpApplication.class, WeatherMcpProtocolTest.Fixture.class })
class WeatherMcpProtocolTest {

    private static final String PROVIDER = "https://test.re.qweatherapi.com";
    private static final String LOOKUP = PROVIDER
            + "/geo/v2/city/lookup?location=%E6%B7%B1%E5%9C%B3&lang=zh&number=1";
    private static final String CURRENT = PROVIDER + "/v7/weather/now?location=101280601&lang=zh&unit=m";
    private static final String FORECAST = PROVIDER + "/v7/weather/3d?location=101280601&lang=zh&unit=m";
    private static final String TEST_KEY = "test-key";
    private static final String LOCATION_RESPONSE = """
            {"code":"200","location":[{"id":"101280601","name":"深圳","adm1":"广东省",
              "country":"中国","tz":"Asia/Shanghai"}]}
            """;

    @LocalServerPort
    int port;

    @Autowired
    ProviderFixture provider;

    @Autowired
    ObjectMapper json;

    @AfterEach
    void resetProvider() {
        provider.http().reset();
    }

    @Test
    void initializesDiscoversAndCallsWeatherOverStreamableHttp() throws Exception {
        expectLookup();
        expectLookup();
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(encoded)) {
            gzip.write("""
                    {"code":"200","fxLink":"https://www.qweather.com/weather/shenzhen-101280601.html",
                     "now":{"obsTime":"2026-12-30T01:58+08:00","text":"多云","temp":"19"}}
                    """.getBytes(StandardCharsets.UTF_8));
        }
        provider.http().expect(requestTo(CURRENT))
                .andExpect(header("X-QW-Api-Key", TEST_KEY))
                .andExpect(header(HttpHeaders.ACCEPT_ENCODING, "gzip"))
                .andRespond(withSuccess(encoded.toByteArray(), MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.CONTENT_ENCODING, "gzip"));
        provider.http().expect(requestTo(FORECAST))
                .andExpect(header("X-QW-Api-Key", TEST_KEY))
                .andRespond(withSuccess("""
                        {"code":"200","daily":[
                          {"fxDate":"2026-12-30","textDay":"阴","textNight":"多云","tempMax":"19","tempMin":"13"},
                          {"fxDate":"2026-12-31","textDay":"晴","textNight":"晴","tempMax":"21","tempMin":"16"}]}
                        """, MediaType.APPLICATION_JSON));

        try (McpSyncClient client = connect()) {
            assertThat(client.getServerInfo().name()).isEqualTo("llm-matrix-weather");
            assertThat(client.listTools().tools()).singleElement().satisfies(tool -> {
                assertThat(tool.name()).isEqualTo("get_weather");
                assertThat(tool.inputSchema().required()).containsExactly("city");
                assertThat(tool.inputSchema().properties()).containsOnlyKeys("city", "date");
            });
            CallToolResult current = call(client, Map.of("city", "深圳"));
            assertThat(current.isError()).isFalse();
            assertThat(json.valueToTree(current.structuredContent()).path("temperature").asInt()).isEqualTo(19);
            assertThat(json.valueToTree(current.structuredContent()).path("sourceUrl").asText())
                    .isEqualTo("https://www.qweather.com/weather/shenzhen-101280601.html");

            CallToolResult forecast = call(client, Map.of("city", "深圳", "date", "tomorrow"));
            assertThat(forecast.isError()).isFalse();
            var payload = json.valueToTree(forecast.structuredContent());
            assertThat(payload.path("date").asText()).isEqualTo("2026-12-31");
            assertThat(payload.path("conditionDay").asText()).isEqualTo("晴");
            assertThat(payload.path("temperatureMax").asInt()).isEqualTo(21);
            assertThat(json.readTree(((TextContent) forecast.content().getFirst()).text())).isEqualTo(payload);
        }
        provider.http().verify();
    }

    @Test
    void rejectsInvalidDateAndReturnsSanitizedToolErrors() {
        provider.http().expect(requestTo(LOOKUP))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        provider.http().expect(requestTo(LOOKUP))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body(TEST_KEY));
        expectLookup();
        expectLookup();
        provider.http().expect(requestTo(FORECAST))
                .andRespond(withSuccess("""
                        {"code":"200","daily":[{"fxDate":"2026-12-31","textDay":"晴"}]}
                        """, MediaType.APPLICATION_JSON));

        try (McpSyncClient client = connect()) {
            assertError(call(client, Map.of("city", "深圳", "date", "2026-99-31")), "INVALID_ARGUMENTS");
            assertError(call(client, Map.of("city", "深圳")), "CITY_NOT_FOUND");
            assertError(call(client, Map.of("city", "深圳")), "WEATHER_UNAVAILABLE");
            assertError(call(client, Map.of("city", "深圳", "date", "2027-01-02")), "DATE_OUT_OF_RANGE");
            assertError(call(client, Map.of("city", "深圳", "date", "2026-12-31")), "WEATHER_UNAVAILABLE");
        }
        provider.http().verify();
    }

    @Test
    void rejectsBrowserOrigin() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/mcp"))
                .header("Origin", "https://untrusted.example")
                .GET().build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        }
    }

    private void expectLookup() {
        provider.http().expect(requestTo(LOOKUP))
                .andExpect(header("X-QW-Api-Key", TEST_KEY))
                .andRespond(withSuccess(LOCATION_RESPONSE, MediaType.APPLICATION_JSON));
    }

    private McpSyncClient connect() {
        var transport = HttpClientStreamableHttpTransport.builder(baseUrl()).endpoint("/mcp").build();
        McpSyncClient client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(6)).build();
        try {
            client.initialize();
            return client;
        } catch (RuntimeException ex) {
            client.close();
            throw ex;
        }
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    private static CallToolResult call(McpSyncClient client, Map<String, Object> args) {
        return client.callTool(new CallToolRequest("get_weather", args));
    }

    private void assertError(CallToolResult result, String code) {
        assertThat(result.isError()).isTrue();
        assertThat(json.valueToTree(result.structuredContent()).path("code").asText()).isEqualTo(code);
        assertThat(result.toString()).doesNotContain(TEST_KEY, PROVIDER);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {

        @Bean
        ProviderFixture provider() {
            RestClient.Builder builder = RestClient.builder();
            MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
            return new ProviderFixture(server, new QWeatherClient(builder, "test.re.qweatherapi.com", TEST_KEY));
        }

        @Bean
        @Primary
        WeatherService testWeatherService(ProviderFixture provider) {
            return new WeatherService(provider.client(),
                    Clock.fixed(Instant.parse("2026-12-29T18:00:00Z"), ZoneOffset.UTC));
        }
    }

    record ProviderFixture(MockRestServiceServer http, QWeatherClient client) {}
}
