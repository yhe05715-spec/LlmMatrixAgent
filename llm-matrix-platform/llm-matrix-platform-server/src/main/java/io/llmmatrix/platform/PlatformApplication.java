package io.llmmatrix.platform;

import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@RestController
public class PlatformApplication {
    public static void main(String[] args) {
        SpringApplication.run(PlatformApplication.class, args);
    }

    @GetMapping("/health")
    public String health() { return "ok"; }

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> adminConnector(
            @Value("${ADMIN_ADDRESS:127.0.0.1}") String address,
            @Value("${ADMIN_PORT:8082}") int port) {
        return factory -> {
            Connector admin = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            admin.setProperty("address", address);
            admin.setPort(port);
            factory.addAdditionalTomcatConnectors(admin);
        };
    }
}
