package io.llmmatrix.platform.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.llmmatrix.platform.api.ApiException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class UploadValidatorTest {
    private final UploadValidator validator = new UploadValidator(false);

    @Test
    void validatesRawUtf8AndCanonicalizesSourceWithoutChangingPathOrQuery() {
        var upload = validator.validate(file("doc.MD", "# 证据\r\n"), " 标题 ",
                "HTTPS://DOCS.JIGUANG.CN:443/some%20path?topic=a%2Fb#section", null, " all ");

        assertThat(upload.title()).isEqualTo("标题");
        assertThat(upload.sourceUrl()).isEqualTo("https://docs.jiguang.cn/some%20path?topic=a%2Fb");
        assertThat(upload.platform()).isEqualTo("ALL");
        assertThat(upload.appliesTo()).isEqualTo("ALL");
        assertThat(upload.rawContent()).isEqualTo("# 证据\r\n");
    }

    @Test
    void allowsSyntheticSamplesOnlyInTheIsolatedConfiguration() {
        String sample = "https://example.invalid/sample";
        assertThatThrownBy(() -> validator.validate(file("a.md", "# 证据"), "标题", sample, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("来源");
        assertThat(new UploadValidator(true).validate(file("a.md", "# 证据"), "标题", sample, null, null)
                .sourceUrl()).isEqualTo(sample);
        assertThatThrownBy(() -> new UploadValidator(true).validate(file("a.md", "# 证据"), "标题",
                "https://example.invalid.example.com/sample", null, null)).isInstanceOf(ApiException.class);
    }

    @Test
    void markdownAndExtractedContentUseTheSameCanonicalOfficialSource() {
        String source = "HTTPS://WWW.ENGAGELAB.COM:443/zh_CN/docs/marketing-automation/console/create-Journey#settings";
        String raw = "# 创建旅程\n\n参考说明。";
        var uploaded = validator.validate(file("journey.md", raw), "标题", source, null, null);
        var extracted = validator.validateMarkdown("标题", source, "ALL", "ALL", raw);

        assertThat(uploaded).isEqualTo(extracted);
        assertThat(uploaded.sourceUrl()).isEqualTo(
                "https://www.engagelab.com/zh_CN/docs/marketing-automation/console/create-Journey");
        assertThatThrownBy(() -> validator.validate(file("other.md", raw), "标题",
                "https://www.engagelab.com/docs/email/getting-started", null, null))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> validator.validateMarkdown("标题", source, null, null,
                "文".repeat(UploadValidator.MAX_BYTES / 3 + 1)))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.status()).isEqualTo(413));
    }

    @Test
    void rejectsBinaryOversizeBlankAndSensitiveFiles() {
        String source = "https://docs.jiguang.cn/example";
        byte[] oversized = new byte[UploadValidator.MAX_BYTES + 1];
        var badUtf8 = new MockMultipartFile("file", "x.md", "text/markdown", new byte[]{(byte) 0xFF});
        var largeFile = new MockMultipartFile("file", "x.md", "text/markdown", oversized);
        assertThatThrownBy(() -> validator.validate(badUtf8, "标题", source, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> validator.validate(file("x.md", "abc\u0000"), "标题", source, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> validator.validate(largeFile, "标题", source, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("2 MiB");
        assertThatThrownBy(() -> validator.validate(file("x.md", " \n\t"), "标题", source, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("为空");
        assertThatThrownBy(() -> validator.validate(file("x.md", "# 内部机密"), "标题", source, null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("敏感信息");
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/markdown", content.getBytes(StandardCharsets.UTF_8));
    }
}
