package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import io.llmmatrix.platform.catalog.ApplicationCredentials;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationBoundaryTest {
    private static final int ADMIN_PORT = 8082;
    private static final int APP_PORT = 8080;
    private static final String ORIGIN = "http://127.0.0.1:8082";
    private static final String JPUSH_KEY = "jpush-synthetic-service-key";
    private static final String MA_KEY = "ma-synthetic-service-key-01";
    private static final String PRIVATE_KEY = "private-synthetic-service-key";
    private static final String RETRIEVAL = "/api/v1/retrievals";
    private static final String EVIDENCE = "/api/v1/evidence/check";
    private static final String CHAT = "/v1/chat/completions";
    private static final String DIAGNOSTIC = "/api/admin/retrieval-tests";

    @Test
    void resolvesTheCallerFromTheCredentialAndKeepsLocalAdminSeparate() throws Exception {
        var boundary = new Boundary(ADMIN_PORT, ORIGIN, JPUSH_KEY, MA_KEY, PRIVATE_KEY, credentials());
        assertThat(invoke(boundary, RETRIEVAL, APP_PORT, JPUSH_KEY, false)).isEqualTo(Caller.JPUSH_SUPPORT);
        assertThat(invoke(boundary, RETRIEVAL, APP_PORT, MA_KEY, false)).isEqualTo(Caller.ENGAGELAB_MA);
        assertThat(invoke(boundary, EVIDENCE, APP_PORT, MA_KEY, false)).isEqualTo(Caller.ENGAGELAB_MA);
        assertThat(invoke(boundary, CHAT, APP_PORT, PRIVATE_KEY, false)).isEqualTo(Caller.PRIVATE_TEST);
        assertThat(invoke(boundary, DIAGNOSTIC, ADMIN_PORT, null, true)).isEqualTo(Caller.LOCAL_ADMIN);
        assertDenied(boundary, RETRIEVAL, APP_PORT, PRIVATE_KEY, false, 403);
        assertDenied(boundary, DIAGNOSTIC, APP_PORT, MA_KEY, true, 403);
        assertDenied(boundary, DIAGNOSTIC, ADMIN_PORT, MA_KEY, false, 403);
        assertDenied(boundary, RETRIEVAL, ADMIN_PORT, MA_KEY, true, 403);
    }

    @Test
    void optionalMaCredentialLeavesJpushAvailable() throws Exception {
        var boundary = new Boundary(ADMIN_PORT, ORIGIN, JPUSH_KEY, "", PRIVATE_KEY, credentials());
        assertDenied(boundary, RETRIEVAL, APP_PORT, MA_KEY, false, 401);
        assertDenied(boundary, CHAT, APP_PORT, MA_KEY, false, 401);
        assertDenied(boundary, RETRIEVAL, APP_PORT, "", false, 401);
        assertThat(invoke(boundary, RETRIEVAL, APP_PORT, JPUSH_KEY, false)).isEqualTo(Caller.JPUSH_SUPPORT);
    }

    @Test
    void rejectsSharedOrWeakApplicationCredentials() {
        for (String invalid : new String[]{JPUSH_KEY, PRIVATE_KEY, "short"}) {
            assertThatThrownBy(() -> new Boundary(ADMIN_PORT, ORIGIN, JPUSH_KEY, invalid, PRIVATE_KEY, credentials()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static ApplicationCredentials credentials() {
        var credentials = mock(ApplicationCredentials.class);
        when(credentials.legacyEnabled(anyString())).thenReturn(true);
        return credentials;
    }

    private static Caller invoke(Boundary boundary, String path, int port, String key, boolean adminHeaders) throws Exception {
        var capture = new AtomicReference<Caller>();
        var response = new MockHttpServletResponse();
        boundary.requestBoundary(new ObjectMapper()).doFilter(request(path, port, key, adminHeaders), response,
                (req, res) -> {
                    capture.set(RequestContext.caller());
                    assertThat(RequestContext.requestId()).isEqualTo(response.getHeader("X-Request-Id"));
                });
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(RequestContext.caller()).isEqualTo(Caller.ANONYMOUS);
        return capture.get();
    }

    private static void assertDenied(Boundary boundary, String path, int port, String key,
                                     boolean adminHeaders, int expected) throws Exception {
        var response = new MockHttpServletResponse();
        boundary.requestBoundary(new ObjectMapper()).doFilter(request(path, port, key, adminHeaders), response,
                (req, res) -> { throw new AssertionError("Denied requests must not reach a controller"); });
        assertThat(response.getStatus()).isEqualTo(expected);
        assertThat(response.getHeader("X-Request-Id")).isNotBlank();
        assertThat(RequestContext.caller()).isEqualTo(Caller.ANONYMOUS);
    }

    private static MockHttpServletRequest request(String path, int port, String key, boolean adminHeaders) {
        var request = new MockHttpServletRequest("POST", path);
        request.setLocalPort(port);
        if (key != null) request.addHeader("Authorization", "Bearer " + key);
        if (adminHeaders) {
            request.addHeader("Host", "127.0.0.1:8082");
            request.addHeader("Origin", ORIGIN);
            request.addHeader("X-Matrix-UI", "admin");
        }
        return request;
    }
}
