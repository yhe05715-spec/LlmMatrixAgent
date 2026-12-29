package io.llmmatrix.agent;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.llmmatrix.agent.api.SupportChat.Agent;
import io.llmmatrix.agent.core.chat.SupportChatService;
import io.llmmatrix.agent.core.chat.SupportChatService.Clients;
import io.llmmatrix.agent.core.citation.EvidencePolicy;
import io.llmmatrix.agent.core.client.GenerationClient;
import io.llmmatrix.agent.core.client.HttpKnowledgeClient;
import io.llmmatrix.agent.core.client.KnowledgeClient;
import io.llmmatrix.agent.core.client.PlatformErrors;
import io.llmmatrix.agent.core.client.SpringAiGenerationClient;
import io.llmmatrix.agent.core.session.SessionStore;
import io.llmmatrix.agent.portal.RequestLimits;
import io.llmmatrix.agent.portal.VisitorRequestPolicy;

@SpringBootApplication
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    @Bean
    SupportChatService supportChatService(@Value("${agent.platform-url}") String configuredUrl,
            @Value("${agent.platform-api-key}") String jpushKey,
            @Value("${agent.ma-platform-api-key}") String maKey,
            @Value("${AGENT_KNOWLEDGE_TIMEOUT_SECONDS:30}") int knowledgeTimeout,
            @Value("${AGENT_GENERATION_TIMEOUT_SECONDS:35}") int generationTimeout,
            @Value("${AGENT_EXTRACTIVE:false}") boolean extractive, ObjectMapper mapper) {
        String url = platformOrigin(configuredUrl);
        if (!validKey(jpushKey)) {
            throw new IllegalArgumentException("PLATFORM_API_KEY is required and cannot contain whitespace");
        }
        var errors = new PlatformErrors(mapper);
        var knowledgeRequests = requestFactory(Duration.ofSeconds(knowledgeTimeout));
        var generationRequests = requestFactory(Duration.ofSeconds(generationTimeout));
        var clients = new EnumMap<Agent, Clients>(Agent.class);
        clients.put(Agent.JPUSH, clients(Agent.JPUSH, url, jpushKey, knowledgeRequests, generationRequests,
                errors, mapper, extractive));
        if (validKey(maKey) && !maKey.equals(jpushKey)) {
            clients.put(Agent.MA, clients(Agent.MA, url, maKey, knowledgeRequests, generationRequests,
                    errors, mapper, extractive));
        }
        return new SupportChatService(clients);
    }

    private static Clients clients(Agent agent, String url, String key, JdkClientHttpRequestFactory knowledgeRequests,
                                   JdkClientHttpRequestFactory generationRequests, PlatformErrors errors,
                                   ObjectMapper mapper, boolean extractive) {
        return new Clients(knowledgeClient(url, key, knowledgeRequests, errors),
                generationClient(agent, url, key, generationRequests, errors, mapper, extractive),
                new EvidencePolicy(mapper, extractive, agent));
    }

    private static KnowledgeClient knowledgeClient(String url, String key, JdkClientHttpRequestFactory requests,
                                                   PlatformErrors errors) {
        RestClient client = RestClient.builder().baseUrl(url)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                .requestFactory(requests)
                .defaultStatusHandler(HttpStatusCode::isError,
                        (request, response) -> errors.handleError(request.getURI(), request.getMethod(), response))
                .build();
        return new HttpKnowledgeClient(client);
    }

    private static GenerationClient generationClient(Agent agent, String url, String key,
            JdkClientHttpRequestFactory requests, PlatformErrors errors, ObjectMapper mapper, boolean extractive) {
        var api = OpenAiApi.builder().baseUrl(url).apiKey(key)
                .restClientBuilder(RestClient.builder().requestFactory(requests))
                .responseErrorHandler(errors)
                .build();
        var model = OpenAiChatModel.builder().openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model("public-chat").build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .build();
        return new SpringAiGenerationClient(ChatClient.create(model), mapper, agent, extractive);
    }

    @Bean
    SessionStore sessionStore() {
        return new SessionStore(Clock.systemUTC(), Duration.ofMinutes(30), 500);
    }

    @Bean
    RequestLimits requestLimits() {
        return new RequestLimits(Clock.systemUTC());
    }

    @Bean
    VisitorRequestPolicy visitorRequestPolicy(@Value("${agent.cookie-secure}") boolean secure,
                                              @Value("${agent.public-origin}") String origin,
                                              @Value("${agent.trusted-proxy}") String trustedProxy) {
        return new VisitorRequestPolicy(secure, origin, trustedProxy);
    }

    private static String platformOrigin(String url) {
        URI target = URI.create(url);
        if (target.getHost() == null || target.getUserInfo() != null || target.getQuery() != null
                || target.getFragment() != null || !(target.getPath().isEmpty() || "/".equals(target.getPath()))
                || !("http".equalsIgnoreCase(target.getScheme()) || "https".equalsIgnoreCase(target.getScheme()))) {
            throw new IllegalArgumentException("PLATFORM_URL must be an HTTP(S) origin");
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static boolean validKey(String key) {
        return !key.isBlank() && key.chars().noneMatch(Character::isWhitespace);
    }

    private static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(timeout);
        return factory;
    }

}
