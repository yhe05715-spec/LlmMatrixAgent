package io.llmmatrix.mcp.weather;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;

class WeatherServiceTest {

    @ParameterizedTest
    @CsvSource({
            "test.qweatherapi.com,''",
            "'',test-key",
            "test.qweatherapi.com.attacker.example,test-key",
            "https://test.qweatherapi.com,test-key",
            "test.qweatherapi.com,'invalid secret with spaces'"
    })
    void missingOrUnsafeProviderConfigurationNeverStartsARequest(String host, String key) {
        RestClient.Builder builder = RestClient.builder().requestInterceptor((request, body, execution) -> {
            throw new AssertionError("Request reached an unconfigured weather provider");
        });
        var service = new WeatherService(new QWeatherClient(builder, host, key), Clock.systemUTC());

        assertThatExceptionOfType(WeatherFailure.class)
                .isThrownBy(() -> service.getWeather(Map.of("city", "深圳")))
                .matches(failure -> failure.reason() == WeatherFailure.Reason.WEATHER_NOT_CONFIGURED);
    }
}
