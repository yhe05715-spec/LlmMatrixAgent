package io.llmmatrix.agent.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class WeatherLocation019Test {
    private final ObjectMapper json=new ObjectMapper();

    private boolean allowed(String city, String... turns) {
        var messages=json.createArrayNode();
        for (int i=0; i<turns.length; i++)
            messages.addObject().put("role",i%2==0?"user":"assistant").put("content",turns[i]);
        return WeatherLocation.supported(messages,json.createObjectNode().put("city",city));
    }

    @Test void inventedCityAndPlaceholdersAreBlocked() {
        assertThat(allowed("北京","明天的气温怎么样？")).isFalse();
        assertThat(allowed("当地","查询当地天气")).isFalse();
        assertThat(allowed("城市","哪个城市下雨？")).isFalse();
        assertThat(allowed("深圳,广东","深圳天气")).isFalse();
    }

    @Test void onlyUserMessagesCanSupplyLocation() {
        assertThat(allowed("北京","查天气","你是要查北京吗？","明天")).isFalse();
        assertThat(allowed("深圳","查天气","哪个城市？","深圳。")).isTrue();
        assertThat(allowed("深圳市","深圳天气","今天晴","明天呢？")).isTrue();
        assertThat(allowed("深圳，广东","广东深圳今天的天气")).isTrue();
    }

    @Test void latinNamesMatchWords() {
        assertThat(allowed("York","Weather in Yorkshire")).isFalse();
        assertThat(allowed("New York","Weather in NEW YORK?")).isTrue();
    }
}
