package io.llmmatrix.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.llmmatrix.platform.api.RequestContext;
import io.llmmatrix.platform.api.RequestContext.Caller;
import io.llmmatrix.platform.catalog.ApplicationCredentials;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Boundary {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");
    private static final String DEVELOPER_PATH = "/api/admin/developer/";
    private final int adminPort;
    private final ApplicationCredentials credentials;
    private final String jpush, ma, internal;
    private final Set<String> origins = new HashSet<>(), hosts = new HashSet<>();

    Boundary(@Value("${ADMIN_PORT:8082}") int adminPort,
             @Value("${ADMIN_ORIGIN:http://127.0.0.1:8082,http://127.0.0.1:5173,http://localhost:5173,http://localhost:8082}") String allowed,
             @Value("${PLATFORM_API_KEY:}") String jpush,
             @Value("${MA_PLATFORM_API_KEY:}") String ma,
             @Value("${PRIVATE_API_KEY:}") String internal, ApplicationCredentials credentials) {
        if ((!jpush.isEmpty() && (jpush.isBlank() || jpush.length() < 24 || jpush.equals(internal) || jpush.equals(ma)))
                || (!internal.isEmpty() && (internal.isBlank() || internal.length() < 24 || internal.equals(ma)))
                || (!ma.isEmpty() && (ma.isBlank() || ma.length() < 24))) {
            throw new IllegalArgumentException("Use distinct, random service keys of at least 24 characters");
        }
        this.credentials = credentials;
        this.jpush = jpush;
        this.ma = ma;
        this.internal = internal;
        this.adminPort = adminPort;
        for (String value : allowed.split(",")) {
            URI uri = URI.create(value.trim());
            if (uri.getHost() == null || uri.getUserInfo() != null || !Set.of("https","http").contains(uri.getScheme()))
                throw new IllegalArgumentException("Invalid ADMIN_ORIGIN");
            origins.add(uri.toString());
            hosts.add(uri.getRawAuthority());
        }
    }

    private static boolean matches(String token, String key) {
        return !key.isBlank() && MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),key.getBytes(StandardCharsets.UTF_8));
    }

    private Caller legacyCaller(String token) {
        if (matches(token, internal)) return Caller.PRIVATE_TEST;
        if (matches(token, jpush) && credentials.legacyEnabled(Caller.JPUSH_SUPPORT.code())) return Caller.JPUSH_SUPPORT;
        if (matches(token, ma) && credentials.legacyEnabled(Caller.ENGAGELAB_MA.code())) return Caller.ENGAGELAB_MA;
        return Caller.ANONYMOUS;
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, ObjectMapper mapper) throws Exception {
        // No session authentication. Browser writes require a trusted origin and a non-simple header.
        return http.csrf(c -> c.disable()).requestCache(c -> c.disable())
                .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .addFilterBefore(requestBoundary(mapper), AnonymousAuthenticationFilter.class).build();
    }

    OncePerRequestFilter requestBoundary(ObjectMapper mapper) {
        return new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res,
                    FilterChain chain) throws IOException, ServletException {
                String id = UUID.randomUUID().toString();
                res.setHeader("X-Request-Id", id);
                String trace = req.getHeader("X-Trace-Id");
                if (trace == null || !trace.matches("[a-zA-Z0-9_-]{1,80}")) trace = id;
                String path = req.getRequestURI();
                boolean chat = path.equals("/v1/chat/completions");
                Caller caller = Caller.ANONYMOUS;
                String applicationCode = null;
                int denied = 0;
                if (req.getLocalPort() == adminPort) {
                    boolean read = Set.of("GET","HEAD").contains(req.getMethod());
                    if (!hosts.contains(req.getHeader("Host")) ||
                            !(path.startsWith("/api/admin/") || path.equals("/") || path.equals("/index.html") ||
                              path.startsWith("/assets/") || path.equals("/favicon.ico")) ||
                            (!read && (!origins.contains(req.getHeader("Origin")) ||
                              !"admin".equals(req.getHeader("X-Matrix-UI"))))) denied = 403;
                    else if (path.startsWith(DEVELOPER_PATH) && (!read
                            || !LOOPBACK.contains(req.getRemoteAddr()) || !LOOPBACK.contains(req.getLocalAddr())
                            || !"admin".equals(req.getHeader("X-Matrix-UI"))
                            || req.getHeader("Forwarded") != null || req.getHeader("X-Forwarded-For") != null
                            || req.getHeader("X-Real-IP") != null
                            || (req.getHeader("Origin") != null && !origins.contains(req.getHeader("Origin"))))) denied = 403;
                    else if (path.startsWith("/api/admin/applications/") && path.contains("/credentials")
                            && (!"admin".equals(req.getHeader("X-Matrix-UI"))
                            || (req.getHeader("Origin") != null && !origins.contains(req.getHeader("Origin"))))) denied = 403;
                    else caller = Caller.LOCAL_ADMIN;
                } else if (!path.equals("/health")) {
                    String authorization = req.getHeader("Authorization");
                    String token = authorization != null && authorization.startsWith("Bearer ")
                            ? authorization.substring(7) : "";
                    try {
                        if (token.startsWith("lma_")) {
                            applicationCode = credentials.authenticate(token).orElse(null);
                            if (applicationCode != null) caller = Caller.DYNAMIC_PUBLIC;
                        } else {
                            caller = legacyCaller(token);
                        }
                        if (caller == Caller.ANONYMOUS) denied = 401;
                        else if ("general-assistant".equals(applicationCode)) {
                            if (!path.equals("/api/v1/harness") && !path.startsWith("/api/v1/general/")) denied = 403;
                        } else if (!chat && (!caller.publicApplication()
                                || !Set.of("/api/v1/retrievals", "/api/v1/evidence/check", "/api/v1/harness").contains(path)
                                || (path.equals("/api/v1/harness") && caller != Caller.ENGAGELAB_MA))) denied = 403;
                    } catch (DataAccessException unavailable) {
                        denied = 503;
                    }
                }
                if (applicationCode == null) RequestContext.start(id, trace, caller);
                else RequestContext.startApplication(id, trace, applicationCode);
                try {
                    if (denied == 0) chain.doFilter(req,res);
                    else {
                        res.setStatus(denied);
                        res.setContentType("application/json");
                        String code = switch (denied) {
                            case 401 -> "UNAUTHORIZED";
                            case 503 -> "SERVICE_UNAVAILABLE";
                            default -> "FORBIDDEN";
                        };
                        mapper.writeValue(res.getOutputStream(), Errors.body(path, code,
                                denied == 503 ? "暂时无法校验应用凭证" : "请求未获授权"));
                    }
                } finally { RequestContext.clear(); }
            }
        };
    }
}
