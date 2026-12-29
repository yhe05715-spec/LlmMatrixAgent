package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import jakarta.annotation.PreDestroy;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.BasicHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.net.InetAddressUtils;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class OfficialPageFetcher {
    private static final String HOST = "www.engagelab.com";
    private static final Pattern PAGE_PATH = Pattern.compile(
            "/(?:zh_CN/)?docs/marketing-automation/(?:[A-Za-z0-9_-][A-Za-z0-9._-]*/)*"
                    + "[A-Za-z0-9_-][A-Za-z0-9._-]*/?");
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int TOTAL_SECONDS = 15;
    private static final Timeout CONNECT = Timeout.ofSeconds(3);
    private final InetAddress configuredAddress;
    private final ThreadPoolExecutor exchanges = new ThreadPoolExecutor(
            0, 4, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "ma-page-download");
                thread.setDaemon(true);
                return thread;
            });

    public OfficialPageFetcher(@Value("${MA_DOCS_PUBLIC_IP:}") String publicIp) {
        configuredAddress = parseConfiguredAddress(publicIp);
    }

    public static URI canonicalUri(String value) {
        if (value == null || value.length() > 2048) {
            throw invalidUrl();
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw invalidUrl();
        }
        String path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !HOST.equalsIgnoreCase(uri.getHost())
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || path == null
                || !(HOST.equalsIgnoreCase(uri.getRawAuthority())
                    || (HOST + ":443").equalsIgnoreCase(uri.getRawAuthority()))
                || !PAGE_PATH.matcher(path).matches()) {
            throw invalidUrl();
        }
        return URI.create("https://" + HOST + path);
    }

    Page fetch(URI uri) {
        HttpGet request = new HttpGet(uri);
        request.setHeader("Accept", "text/html, application/xhtml+xml");
        request.setHeader("Accept-Encoding", "gzip");
        Future<Page> pending;
        try {
            pending = exchanges.submit(() -> download(request));
        } catch (RejectedExecutionException busy) {
            throw new ApiException(429, "RATE_LIMITED", "网页导入繁忙，请稍后重试");
        }
        try {
            return pending.get(TOTAL_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            throw unavailable("网页下载超时，请稍后重试");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable("网页下载已中断，请重试");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof ApiException error) {
                throw error;
            }
            throw unavailable("无法下载官方网页，请稍后重试或上传 Markdown");
        } finally {
            // Abort socket I/O even if the worker is blocked on a response body.
            request.cancel();
            pending.cancel(true);
        }
    }

    private Page download(HttpGet request) throws IOException {
        InetAddress[] addresses = checkedAddresses(configuredAddress == null
                ? InetAddress.getAllByName(HOST) : new InetAddress[]{configuredAddress});
        if (request.isCancelled()) {
            throw new IOException("Request cancelled");
        }
        var tls = DefaultClientTlsStrategy.createDefault();
        var operator = new DefaultHttpClientConnectionOperator(proxy -> new Socket(Proxy.NO_PROXY),
                null, new PinnedDns(addresses[0]), scheme -> "https".equals(scheme) ? tls : null);
        var manager = new BasicHttpClientConnectionManager(operator, null);
        manager.setConnectionConfig(ConnectionConfig.custom().setConnectTimeout(CONNECT)
                .setSocketTimeout(Timeout.ofSeconds(TOTAL_SECONDS)).build());
        manager.setTlsConfig(TlsConfig.custom().setHandshakeTimeout(CONNECT).build());
        // Preserve hostname verification and pin the direct socket to a vetted IP.
        try (var client = HttpClients.custom().setConnectionManager(manager)
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement()
                .disableContentCompression().disableAuthCaching()
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(CONNECT)
                        .setResponseTimeout(Timeout.ofSeconds(TOTAL_SECONDS)).build())
                .build()) {
            var response = client.executeOpen(null, request, null);
            try {
                return read(response);
            } finally {
                request.cancel();
                response.close();
            }
        }
    }

    static Page read(ClassicHttpResponse response) throws IOException {
        if (response.getCode() >= 300 && response.getCode() < 400) {
            throw unavailable("官方网页返回重定向，请填写最终的官方文档地址");
        }
        if (response.getCode() != 200) {
            throw unavailable("官方网页不可用，请稍后重试或上传 Markdown");
        }
        HttpEntity entity = response.getEntity();
        Header typeHeader = response.getFirstHeader("Content-Type");
        if (entity == null || typeHeader == null || response.countHeaders("Content-Type") != 1) {
            throw unsupported();
        }
        ContentType type;
        try {
            type = ContentType.parse(typeHeader.getValue());
        } catch (RuntimeException invalidType) {
            throw unsupported();
        }
        if (type == null || (!"text/html".equalsIgnoreCase(type.getMimeType())
                && !"application/xhtml+xml".equalsIgnoreCase(type.getMimeType()))) {
            throw unsupported();
        }
        String encoding = entity.getContentEncoding();
        if (response.countHeaders("Content-Encoding") > 1) {
            throw unsupported();
        }
        boolean gzip = "gzip".equalsIgnoreCase(encoding);
        if (encoding != null && !"identity".equalsIgnoreCase(encoding) && !gzip) {
            throw unsupported();
        }
        if (!gzip && entity.getContentLength() > MAX_BYTES) {
            throw tooLarge();
        }
        InputStream stream = entity.getContent();
        byte[] bytes;
        if (gzip) {
            // Release the inflater without draining the response on limit or decompression failure.
            try (var content = new GZIPInputStream(new FilterInputStream(stream) {
                @Override
                public void close() {}
            })) {
                bytes = bounded(content);
            }
        } else {
            bytes = bounded(stream);
        }
        return new Page(bytes, type.getCharset() == null ? null : type.getCharset().name());
    }

    private static byte[] bounded(InputStream content) throws IOException {
        byte[] bytes = content.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw tooLarge();
        }
        return bytes;
    }

    static InetAddress[] checkedAddresses(InetAddress[] addresses) {
        if (addresses.length == 0 || Arrays.stream(addresses).anyMatch(address -> !isPublicAddress(address))) {
            throw new ApiException(400, "INVALID_URL", "官方域名未解析到可用的公网地址");
        }
        return addresses.clone();
    }

    private static boolean isPublicAddress(InetAddress address) {
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        int third = bytes[2] & 255;
        if (bytes.length == 4) {
            return first != 0 && first != 10 && first != 127 && first < 224
                    && !(first == 100 && second >= 64 && second <= 127)
                    && !(first == 169 && second == 254)
                    && !(first == 172 && second >= 16 && second <= 31)
                    && !(first == 192 && (second == 168 || second == 0 && (third == 0 || third == 2)
                        || second == 88 && third == 99))
                    && !(first == 198 && (second == 18 || second == 19 || second == 51 && third == 100))
                    && !(first == 203 && second == 0 && third == 113);
        }
        // Only IPv6 global unicast. Exclude special-use, documentation, and 6to4 prefixes.
        return (first & 0xe0) == 0x20 && !(first == 0x20 && second == 1
                    && (third < 2 || third == 0x0d && (bytes[3] & 255) == 0xb8))
                && !(first == 0x20 && second == 2)
                && !(first == 0x3f && second == 0xff && third < 16);
    }

    private static InetAddress parseConfiguredAddress(String value) {
        if (value.isEmpty()) {
            return null;
        }
        if ((!InetAddressUtils.isIPv4(value) && !InetAddressUtils.isIPv6(value))
                || value.indexOf('%') >= 0) {
            throw new IllegalArgumentException("MA_DOCS_PUBLIC_IP must be a public IP literal");
        }
        try {
            return checkedAddresses(new InetAddress[]{InetAddress.getByName(value)})[0];
        } catch (UnknownHostException | ApiException invalid) {
            throw new IllegalArgumentException("MA_DOCS_PUBLIC_IP must be a public IP literal");
        }
    }

    private static ApiException invalidUrl() {
        return new ApiException(400, "INVALID_URL", "请输入 EngageLab MA 官方文档的 HTTPS 地址");
    }

    private static ApiException tooLarge() {
        return new ApiException(413, "CONTENT_TOO_LARGE", "网页解压后不得超过 2 MiB");
    }

    private static ApiException unsupported() {
        return new ApiException(415, "UNSUPPORTED_MEDIA_TYPE", "只支持静态 HTML 文档");
    }

    private static ApiException unavailable(String message) {
        return new ApiException(503, "SOURCE_UNAVAILABLE", message);
    }

    @PreDestroy
    void shutdown() {
        exchanges.shutdownNow();
    }

    record Page(byte[] body, String charset) {}

    private record PinnedDns(InetAddress address) implements DnsResolver {
        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            verifyHost(host);
            return new InetAddress[]{address};
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            verifyHost(host);
            return HOST;
        }

        private static void verifyHost(String host) throws UnknownHostException {
            if (!HOST.equalsIgnoreCase(host)) {
                throw new UnknownHostException("Unexpected documentation host");
            }
        }
    }
}
