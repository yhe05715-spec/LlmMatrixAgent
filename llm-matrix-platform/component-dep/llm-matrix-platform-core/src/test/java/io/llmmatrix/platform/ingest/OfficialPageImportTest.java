package io.llmmatrix.platform.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.llmmatrix.platform.api.ApiException;
import io.llmmatrix.platform.ingest.AdminDocuments.Accepted;
import io.llmmatrix.platform.ingest.AdminDocuments.Job;
import io.llmmatrix.platform.ingest.AdminDocuments.Status;
import io.llmmatrix.platform.ingest.OfficialPageFetcher.Page;
import io.llmmatrix.platform.ingest.UploadValidator.UploadInput;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpResponse;
import org.junit.jupiter.api.Test;

class OfficialPageImportTest {
    private static final URI SOURCE =
            URI.create("https://www.engagelab.com/docs/marketing-automation/console/Journey/create-Journey");
    private static final String FIXTURE = """
            <!doctype html>
            <title>Fixture site</title>
            <main>
              <nav>Navigation to exclude</nav>
              <div class="article-content-box">
                <h1>Example guide</h1>
                <div class="content-meta">Changed yesterday</div>
                <div id="article-content-warp">
                  <h2 id="configure">Configure a sample<a class="header-anchor">#</a></h2>
                  <p>Keep <strong>this</strong> paragraph and <code>a | b</code>.</p>
                  <pre><code class="language-json">{
              "example": "```"
            }
            </code></pre>
                  <table><thead><tr><th>Field</th><th>Meaning</th></tr></thead>
                  <tbody><tr><td><code>alpha|beta</code></td><td>Sample value</td></tr></tbody></table>
                  <h3 id="bad value">Details</h3>
                  <h3 id="步骤一：示例">小节</h3>
                  <p><a href="javascript:alert(1)">Link label</a></p>
                  <p hidden>Hidden content</p>
                  <script>Script content</script>
                </div>
              </div>
              <footer>Footer content</footer>
            </main>
            """;

    @Test
    void admitsOnlyTheOfficialDocumentationPathAndNormalizesAuthorityAndFragment() {
        assertThat(OfficialPageFetcher.canonicalUri(
                "HTTPS://WWW.ENGAGELAB.COM:443/docs/marketing-automation/console/Journey/create-Journey#configure"))
                .isEqualTo(SOURCE);
        assertThat(OfficialPageFetcher.canonicalUri("https://www.engagelab.com/zh_CN/docs/marketing-automation/guide")
                .getPath()).isEqualTo("/zh_CN/docs/marketing-automation/guide");
        for (String url : List.of(
                "http://www.engagelab.com/docs/marketing-automation/guide",
                "https://www.engagelab.com:8443/docs/marketing-automation/guide",
                "https://www.engagelab.com:0443/docs/marketing-automation/guide",
                "https://www.engagelab.com./docs/marketing-automation/guide",
                "https://www.engagelab.com.invalid/docs/marketing-automation/guide",
                "https://www.engagelab.com@other.invalid/docs/marketing-automation/guide",
                "https://user@www.engagelab.com/docs/marketing-automation/guide",
                "https://www.engagelab.com/docs/marketing-automation",
                "https://www.engagelab.com/docs/marketing-automation/../guide",
                "https://www.engagelab.com/docs/marketing-automation/%252e%252e/guide",
                "https://www.engagelab.com/docs/marketing-automation/%2fguide",
                "https://www.engagelab.com/docs/marketing-automation//guide",
                "https://www.engagelab.com/docs/marketing-automation/guide?")) {
            expectError(400, "INVALID_URL", () -> OfficialPageFetcher.canonicalUri(url));
        }
    }

    @Test
    void rejectsTheEntireDnsAnswerWhenAnyAddressIsNonPublic() throws Exception {
        var publicIpv4 = InetAddress.getByName("101.32.115.2");
        var publicIpv6 = InetAddress.getByName("2606:4700::1");
        assertThat(OfficialPageFetcher.checkedAddresses(new InetAddress[]{publicIpv4, publicIpv6}))
                .containsExactly(publicIpv4, publicIpv6);
        for (String literal : List.of("0.1.2.3", "10.0.0.1", "100.64.1.2", "127.0.0.1", "169.254.169.254",
                "172.31.0.1", "192.168.1.1", "198.18.0.76", "198.51.100.10", "224.0.0.1",
                "::1", "::ffff:127.0.0.1", "fc00::1", "fe80::1", "2001:db8::1", "2002::1")) {
            var reserved = InetAddress.getByName(literal);
            expectError(400, "INVALID_URL",
                    () -> OfficialPageFetcher.checkedAddresses(new InetAddress[]{publicIpv4, reserved}));
        }
        assertThatThrownBy(() -> new OfficialPageFetcher("127.0.0.1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OfficialPageFetcher("www.engagelab.com")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsRedirectsNonHtmlAndDecodedOversize() throws Exception {
        var redirect = new BasicClassicHttpResponse(302);
        redirect.setHeader("Location", SOURCE.toString());
        expectError(503, "SOURCE_UNAVAILABLE", () -> OfficialPageFetcher.read(redirect));

        var pdf = new BasicClassicHttpResponse(200);
        pdf.setHeader("Content-Type", "application/pdf");
        pdf.setEntity(new ByteArrayEntity(new byte[]{1}, ContentType.APPLICATION_PDF));
        expectError(415, "UNSUPPORTED_MEDIA_TYPE", () -> OfficialPageFetcher.read(pdf));

        byte[] overLimit = new byte[OfficialPageFetcher.MAX_BYTES + 1];
        var compressed = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(compressed)) {
            gzip.write(overLimit);
        }
        var response = new BasicClassicHttpResponse(200);
        response.setHeader("Content-Type", "text/html; charset=UTF-8");
        response.setHeader("Content-Encoding", "gzip");
        response.setEntity(new ByteArrayEntity(compressed.toByteArray(), ContentType.TEXT_HTML, "gzip"));
        expectError(413, "CONTENT_TOO_LARGE", () -> OfficialPageFetcher.read(response));
    }

    @Test
    void extractsStableMarkdownWithStructureAnchorsAndNoActiveContent() {
        var extracted = OfficialPageMarkdown.extract(SOURCE, page(FIXTURE));
        assertThat(extracted.title()).isEqualTo("Example guide");
        assertThat(extracted.markdown())
                .contains("# Example guide", "## [Configure a sample](#configure)", "### Details",
                        "Keep this paragraph and ` a | b `.", "````json\n", "| Field | Meaning |",
                        "| ` alpha\\|beta ` | Sample value |", "Link label",
                        "[小节](#步骤一：示例)", "In this section: Details · 小节")
                .doesNotContain("Navigation to exclude", "Changed yesterday", "Footer content", "Hidden content",
                        "Script content", "bad value", "javascript:");
        assertThat(new MarkdownSplitter().split("Sample", extracted.markdown())).extracting(MarkdownSplitter.Piece::section).noneMatch(path -> path.contains("#configure"));
        var withNewMetadata = OfficialPageMarkdown.extract(SOURCE, page(FIXTURE.replace("Changed yesterday", "Updated")));
        assertThat(withNewMetadata).isEqualTo(extracted);
        expectError(400, "EMPTY_PAGE_CONTENT", () -> OfficialPageMarkdown.extract(SOURCE,
                page("<main><article><h1>Empty</h1><noscript>Enable JavaScript</noscript></article></main>")));
    }

    @Test
    void baseAndFetchFailuresDoNotWriteAndSuccessfulFetchReusesIngestion() {
        var fetcher = mock(OfficialPageFetcher.class);
        var ingestion = mock(IngestionService.class);
        var imports = new UrlImportService(fetcher, new UploadValidator(false), ingestion);
        String disabledBase = "529784a9-bc5d-444d-8e6f-ccb866db7bee";
        String activeBase = "ef284689-2f39-478a-a238-2a66207e288a";
        doThrow(new ApiException(409, "STATE_CONFLICT", "Disabled"))
                .when(ingestion).requireEnabledBase(disabledBase);
        expectError(409, "STATE_CONFLICT", () -> imports.importPage(disabledBase, SOURCE.toString(), false, "01"));
        verifyNoInteractions(fetcher);

        when(fetcher.fetch(SOURCE)).thenThrow(new ApiException(503, "SOURCE_UNAVAILABLE", "Offline"))
                .thenReturn(page(FIXTURE));
        expectError(503, "SOURCE_UNAVAILABLE", () -> imports.importPage(activeBase, SOURCE.toString(), false, "02"));
        verify(ingestion, never()).upload(any(String.class), any(UploadInput.class), eq(false), any(String.class));

        var result = new Accepted(new Job("job", "document", "version", Status.PENDING, null), true);
        when(ingestion.upload(eq(activeBase), any(UploadInput.class), eq(true), eq("03"))).thenReturn(result);
        assertThat(imports.importPage(activeBase, SOURCE + "#configure", true, "03")).isEqualTo(result);
        var extracted = OfficialPageMarkdown.extract(SOURCE, page(FIXTURE));
        verify(ingestion).upload(activeBase,
                new UploadInput(extracted.title(), SOURCE.toString(), "ALL", "ALL", extracted.markdown()), true, "03");
    }

    private static Page page(String html) {
        return new Page(html.getBytes(StandardCharsets.UTF_8), "UTF-8");
    }

    private static void expectError(int status, String code, org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatExceptionOfType(ApiException.class).isThrownBy(action).satisfies(failure -> {
            assertThat(failure.status()).isEqualTo(status);
            assertThat(failure.code()).isEqualTo(code);
        });
    }
}
