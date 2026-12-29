package io.llmmatrix.agent.portal;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.ResponseCookie;

import io.llmmatrix.agent.api.SupportChat;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

public final class VisitorRequestPolicy {

    private static final Pattern VISITOR_ID = Pattern.compile(
            "[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}");
    private static final Pattern NUMERIC_IP = Pattern.compile("(?:[0-9.]{7,15}|[0-9a-fA-F:.]{2,45})");

    private final boolean secureCookie;
    private final URI publicOrigin;
    private final String trustedProxy;

    public VisitorRequestPolicy(boolean secureCookie, String publicOrigin, String trustedProxy) {
        this.secureCookie = secureCookie;
        this.publicOrigin = publicOrigin.isBlank() ? null : URI.create(publicOrigin);
        this.trustedProxy = trustedProxy.isBlank() ? null : numericIp(trustedProxy);
        if (!trustedProxy.isBlank() && this.trustedProxy == null) {
            throw new IllegalArgumentException("AGENT_TRUSTED_PROXY must be an IP address");
        }
        if (this.publicOrigin != null && !isOrigin(this.publicOrigin)) {
            throw new IllegalArgumentException("AGENT_PUBLIC_ORIGIN must be an HTTP(S) origin");
        }
    }

    boolean allowedOrigin(HttpServletRequest request) {
        if ("cross-site".equals(request.getHeader("Sec-Fetch-Site"))) {
            return false;
        }
        String origin = request.getHeader("Origin");
        if (origin == null) {
            return true;
        }
        try {
            URI candidate = URI.create(origin);
            if (!isOrigin(candidate)) {
                return false;
            }
            if (publicOrigin != null) {
                return candidate.getScheme().equalsIgnoreCase(publicOrigin.getScheme())
                        && candidate.getHost().equalsIgnoreCase(publicOrigin.getHost())
                        && effectivePort(candidate) == effectivePort(publicOrigin);
            }
            return candidate.getScheme().equalsIgnoreCase(request.getScheme())
                    && candidate.getHost().equalsIgnoreCase(request.getServerName())
                    && effectivePort(candidate) == request.getServerPort();
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    String address(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (trustedProxy != null && trustedProxy.equals(numericIp(remote))) {
            String forwarded = numericIp(request.getHeader("X-Forwarded-For"));
            if (forwarded != null) {
                return forwarded;
            }
        }
        return remote;
    }

    Visitor visitor(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (SupportChat.VISITOR_COOKIE.equals(cookie.getName()) && VISITOR_ID.matcher(cookie.getValue()).matches()) {
                    return new Visitor(cookie.getValue(), false);
                }
            }
        }
        return new Visitor(UUID.randomUUID().toString(), true);
    }

    String cookie(Visitor visitor, HttpServletRequest request) {
        return ResponseCookie.from(SupportChat.VISITOR_COOKIE, visitor.id())
                .httpOnly(true)
                .maxAge(java.time.Duration.ofDays(30))
                .sameSite("Lax")
                .secure(secureCookie || request.isSecure())
                .path("/api/support")
                .build().toString();
    }

    private static boolean isOrigin(URI uri) {
        return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getRawUserInfo() == null && uri.getRawPath().isEmpty()
                && uri.getRawQuery() == null && uri.getRawFragment() == null;
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String numericIp(String value) {
        if (value == null || !NUMERIC_IP.matcher(value).matches()
                || (!value.contains(".") && !value.contains(":"))) {
            return null;
        }
        try {
            return InetAddress.getByName(value).getHostAddress();
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    record Visitor(String id, boolean created) {
    }
}
