package io.llmmatrix.mcp.weather;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.hamcrest.Matchers.startsWith;

import java.time.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class WeatherProvider017Test {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-29T18:00:00Z"), ZoneOffset.UTC);
    private final WeatherService service = new WeatherService(new OpenMeteoClient(builder.build()),clock);

    void lookup() {
        server.expect(requestTo(startsWith("https://geocoding-api.open-meteo.com/")))
            .andExpect(headerDoesNotExist("X-QW-Api-Key"))
            .andRespond(withSuccess("""
                {"results":[{"name":"深圳","id":1795565,"timezone":"Asia/Shanghai","latitude":22.54,"longitude":114.06}]}
                """,MediaType.APPLICATION_JSON));
    }

    void response(String data) {
        lookup();
        server.expect(requestTo(startsWith("https://api.open-meteo.com/v1/forecast?latitude=22.54&longitude=114.06")))
            .andExpect(headerDoesNotExist("X-QW-Api-Key")).andRespond(withSuccess(data,MediaType.APPLICATION_JSON));
    }

    @Test void localTomorrowAndAttribution() {
        response("""
            {"daily":{"time":["2026-12-30","2026-12-31"],"temperature_2m_min":[1,2.5],
            "temperature_2m_max":[3,4.5],"weather_code":[0,2]}}
            """);
        assertThat(service.getWeather(Map.of("city","深圳","date","tomorrow")))
            .containsEntry("date","2026-12-31").containsEntry("temperatureMin",2.5)
            .containsEntry("source","Open-Meteo").containsEntry("geocodingSource","GeoNames")
            .containsEntry("condition","多云");
        server.verify();
    }

    @Test void zeroIsValidTemperature() {
        response("""
            {"current":{"time":"2026-12-30T02:00","temperature_2m":0,"weather_code":0}}
            """);
        assertThat(service.getWeather(Map.of("city","深圳"))).containsEntry("temperature",0.0);
    }

    @Test void incompleteAndStaleDataFailClosed() {
        response("""
            {"current":{"time":"2026-12-30T02:00","temperature_2m":null,"weather_code":0}}
            """);
        response("""
            {"current":{"time":"2026-12-29T02:00","temperature_2m":21,"weather_code":0}}
            """);
        for (int i=0;i<2;i++)
            assertThatThrownBy(()->service.getWeather(Map.of("city","深圳"))).isInstanceOf(WeatherFailure.class);
        server.verify();
    }

    @Test void outsideThreeDaysDoesNotCallForecast() {
        lookup();
        assertThatThrownBy(()->service.getWeather(Map.of("city","深圳","date","2027-01-02")))
            .isInstanceOf(WeatherFailure.class);
        server.verify();
    }

    @Test void ambiguousLookupRequiresRegionAndNoForecast() {
        server.expect(requestTo(startsWith("https://geocoding-api.open-meteo.com/")))
            .andRespond(withSuccess("""
                {"results":[{"name":"同名","feature_code":"PPLA2"},{"name":"同名","feature_code":"PPLA2"}]}
                """,MediaType.APPLICATION_JSON));
        assertThat(service.getWeather(Map.of("city","同名"))).containsEntry("code","CITY_AMBIGUOUS")
            .containsKey("error").doesNotContainKey("temperature");
        server.verify();
    }

    @Test void badDateAndUpstreamFailureDoNotProduceWeather() {
        assertThatThrownBy(()->service.getWeather(Map.of("city","深圳","date","2026-02-31")))
            .isInstanceOf(WeatherFailure.class);
        lookup();
        server.expect(requestTo(startsWith("https://api.open-meteo.com/"))).andRespond(withServerError());
        assertThatThrownBy(()->service.getWeather(Map.of("city","深圳"))).isInstanceOf(WeatherFailure.class);
        server.verify();
    }

    @Test void noAutomaticProviderSwitch() {
        var config = new WeatherMcpApplication();
        assertThatThrownBy(()->config.weatherProvider("unknown","","")).isInstanceOf(IllegalArgumentException.class);
        var q = config.weatherProvider("qweather","","");
        assertThat(q).isInstanceOf(QWeatherClient.class);
        assertThatThrownBy(()->new WeatherService(q,clock).getWeather(Map.of("city","深圳")))
            .isInstanceOfSatisfying(WeatherFailure.class,
                e->assertThat(e.reason()).isEqualTo(WeatherFailure.Reason.WEATHER_NOT_CONFIGURED));
    }
}
