package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.model.Safety;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class UploadValidator {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private final boolean allowSamples;

    public UploadValidator(@Value("${MATRIX_ALLOW_SAMPLES:false}") boolean allowSamples) {
        this.allowSamples = allowSamples;
    }

    public UploadInput validate(MultipartFile file, String title, String sourceUrl, String platform, String appliesTo) {
        if (file == null || file.isEmpty()) {
            throw invalid("Markdown 文件为空");
        }
        if (file.getSize() > MAX_BYTES) {
            throw tooLarge();
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".md")) {
            throw unsupported();
        }
        String raw;
        try (InputStream stream = file.getInputStream()) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw tooLarge();
            }
            raw = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IOException unreadable) {
            throw unsupported();
        }
        return validateContent(title, sourceUrl, platform, appliesTo, raw);
    }

    public UploadInput validateMarkdown(String title, String sourceUrl, String platform, String appliesTo, String raw) {
        if (raw == null) {
            throw invalid("Markdown 正文为空");
        }
        if (raw.length() > MAX_BYTES || raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw tooLarge();
        }
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(raw)) {
            throw unsupported();
        }
        return validateContent(title, sourceUrl, platform, appliesTo, raw);
    }

    private UploadInput validateContent(String title, String sourceUrl, String platform, String appliesTo, String raw) {
        String cleanTitle = optionalLabel(title);
        if (cleanTitle == null || cleanTitle.codePointCount(0, cleanTitle.length()) > 255) {
            throw invalid("标题需在 1 到 255 个字符之间");
        }
        String cleanPlatform = scope(platform);
        String cleanAppliesTo = scope(appliesTo);
        String canonicalUrl = canonicalize(sourceUrl);
        if (raw.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r')) {
            throw unsupported();
        }
        String inspection = raw.replace("\uFEFF", "").strip();
        if (inspection.startsWith("%PDF-") || inspection.startsWith("{\\rtf")) {
            throw unsupported();
        }
        if (inspection.isEmpty()) {
            throw invalid("Markdown 文件为空");
        }
        if (Safety.restricted(raw) || Safety.restricted(cleanTitle) || Safety.restricted(canonicalUrl)
                || Safety.restricted(cleanPlatform) || Safety.restricted(cleanAppliesTo)) {
            throw new ApiException(403, "FORBIDDEN", "上传内容可能包含敏感信息");
        }
        return new UploadInput(cleanTitle, canonicalUrl, cleanPlatform, cleanAppliesTo, raw);
    }

    private String canonicalize(String value) {
        String clean = optionalLabel(value);
        if (clean == null) {
            throw invalid("来源须填写 HTTPS 文档地址");
        }
        URI uri;
        try {
            uri = URI.create(clean);
        } catch (IllegalArgumentException invalidUri) {
            throw invalid("来源地址格式不正确");
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
                || uri.getPort() > 65535) {
            throw invalid("来源须填写 HTTPS 文档地址");
        }
        host = host.toLowerCase(Locale.ROOT);
        if (host.equals("www.engagelab.com")) {
            return OfficialPageFetcher.canonicalUri(clean).toString();
        }
        if (!host.equals("docs.jiguang.cn") && !(allowSamples && host.equals("example.invalid"))) {
            throw new ApiException(403, "FORBIDDEN", "来源主机未获准导入");
        }
        URI absolute = URI.create(uri.toASCIIString());
        String path = absolute.getRawPath();
        String query = absolute.getRawQuery();
        String port = uri.getPort() == -1 || uri.getPort() == 443 ? "" : ":" + uri.getPort();
        String canonical = "https://" + host + port + (path.isEmpty() ? "/" : path) + (query == null ? "" : "?" + query);
        // The canonical URL and scopes form a PostgreSQL B-tree unique key.
        if (canonical.length() > 2048) {
            throw invalid("来源地址过长");
        }
        return canonical;
    }

    private static String scope(String value) {
        String clean = optionalLabel(value);
        if (clean == null || "ALL".equalsIgnoreCase(clean)) {
            return "ALL";
        }
        if (clean.getBytes(StandardCharsets.UTF_8).length > 255) {
            throw invalid("适用范围过长");
        }
        return clean;
    }

    private static String optionalLabel(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String clean = text.strip();
        if (clean.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("字段中包含无效控制字符");
        }
        return clean;
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, "INVALID_REQUEST", message);
    }

    private static ApiException unsupported() {
        return new ApiException(415, "UNSUPPORTED_MEDIA", "仅支持 UTF-8 Markdown 文件");
    }

    private static ApiException tooLarge() {
        return new ApiException(413, "TOO_LARGE", "Markdown 文件最多 2 MiB");
    }

    public record UploadInput(String title, String sourceUrl, String platform, String appliesTo, String rawContent) {
    }
}
