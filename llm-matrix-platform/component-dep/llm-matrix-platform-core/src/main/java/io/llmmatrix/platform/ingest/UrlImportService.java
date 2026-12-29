package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.ingest.AdminDocuments.Accepted;
import org.springframework.stereotype.Service;

@Service
public final class UrlImportService {
    private final OfficialPageFetcher fetcher;
    private final UploadValidator validator;
    private final IngestionService ingestion;

    public UrlImportService(OfficialPageFetcher fetcher, UploadValidator validator, IngestionService ingestion) {
        this.fetcher = fetcher;
        this.validator = validator;
        this.ingestion = ingestion;
    }

    public Accepted importPage(String baseId, String url, boolean reimport, String requestId) {
        var uri = OfficialPageFetcher.canonicalUri(url);
        ingestion.requireEnabledBase(baseId);
        var page = OfficialPageMarkdown.extract(uri, fetcher.fetch(uri));
        var input = validator.validateMarkdown(page.title(), uri.toASCIIString(), "ALL", "ALL", page.markdown());
        return ingestion.upload(baseId, input, reimport, requestId);
    }
}
