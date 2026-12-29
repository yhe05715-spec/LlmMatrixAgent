package io.llmmatrix.agent;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Configuration(proxyBeanMethods = false)
class ChatPages implements WebMvcConfigurer {

    private static final String EMBED = "/embed/ma";
    private static final String DEMO = "/demo/ma";

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String path : new String[]{EMBED, EMBED + "/", DEMO, DEMO + "/"}) {
            registry.addViewController(path).setViewName("forward:/index.html");
        }
    }

    @Bean
    FilterRegistrationBean<Filter> chatFramePolicy() {
        return new FilterRegistrationBean<>((request, response, chain) -> {
            var http = (HttpServletRequest) request;
            var output = (HttpServletResponse) response;
            String path = http.getRequestURI().substring(http.getContextPath().length());
            boolean embedded = EMBED.equals(path) || (EMBED + "/").equals(path);
            output.setHeader("Content-Security-Policy", embedded ? "frame-ancestors 'self'" : "frame-ancestors 'none'");
            output.setHeader("X-Frame-Options", embedded ? "SAMEORIGIN" : "DENY");
            chain.doFilter(request, response);
        });
    }
}
