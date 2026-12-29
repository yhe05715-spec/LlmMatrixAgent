package io.llmmatrix.agent.core.client;

import java.io.IOException;
import java.net.URI;

import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResponseErrorHandler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class PlatformErrors implements ResponseErrorHandler {

    private final ObjectMapper json;

    public PlatformErrors(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean hasError(ClientHttpResponse response) throws IOException {
        return response.getStatusCode().isError();
    }

    @Override
    public void handleError(URI url, HttpMethod method, ClientHttpResponse response) throws IOException {
        if (response.getStatusCode().value() == 403) {
            JsonNode root = readError(response);
            if (root != null && forbiddenContent(root.has("error") ? root.path("error") : root)) {
                throw new RestrictedRequest();
            }
        }
        throw new UpstreamUnavailable(url.getPath(), response.getStatusCode().value());
    }

    private JsonNode readError(ClientHttpResponse response) {
        try {
            byte[] body = response.getBody().readNBytes(1025);
            return body.length > 1024 ? null : json.readTree(body);
        } catch (IOException exception) {
            return null;
        }
    }

    private boolean forbiddenContent(JsonNode error) {
        if (!"FORBIDDEN".equals(error.path("code").asText())) {
            return false;
        }
        String message = error.path("message").asText();
        return "请求含有受限内容".equals(message) || "请移除敏感内容".equals(message);
    }

    public static final class RestrictedRequest extends RuntimeException {
    }
}
