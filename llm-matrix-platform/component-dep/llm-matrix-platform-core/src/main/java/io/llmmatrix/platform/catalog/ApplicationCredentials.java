package io.llmmatrix.platform.catalog;

import io.llmmatrix.platform.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApplicationCredentials {
    private static final Pattern TOKEN = Pattern.compile(
            "lma_([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\\.([A-Za-z0-9_-]{43})");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String FIELDS = "id, label, created_at, revoked_at";

    private final JdbcClient jdbc;
    private final CatalogService catalog;

    public ApplicationCredentials(JdbcClient jdbc, CatalogService catalog) {
        this.jdbc = jdbc;
        this.catalog = catalog;
    }

    public record Credential(UUID id, String label, Instant createdAt, Instant revokedAt) {}
    public record Issued(Credential credential, String secret) {}
    private record Candidate(String code, byte[] digest) {}

    public Optional<String> authenticate(String token) {
        if (token.length() != 84) return Optional.empty();
        var parsed = TOKEN.matcher(token);
        if (!parsed.matches()) return Optional.empty();
        return jdbc.sql("""
                SELECT a.code, c.secret_digest FROM application_credential c
                  JOIN ai_application a ON a.id=c.application_id
                 WHERE c.id=:id AND c.revoked_at IS NULL AND a.enabled AND a.tenant_key='local'
                """).param("id", UUID.fromString(parsed.group(1)))
                .query((rs, row) -> new Candidate(rs.getString(1), rs.getBytes(2))).optional()
                .filter(candidate -> MessageDigest.isEqual(candidate.digest(), digest(token)))
                .map(Candidate::code);
    }

    public boolean legacyEnabled(String code) {
        return jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM ai_application WHERE tenant_key='local' AND code=:code AND enabled)
                """).param("code", code).query(Boolean.class).single();
    }

    @Transactional(readOnly = true)
    public List<Credential> list(UUID app) {
        application(app, false);
        return jdbc.sql("SELECT " + FIELDS + " FROM application_credential WHERE application_id=:app ORDER BY created_at DESC,id")
                .param("app", app).query(ApplicationCredentials::credential).list();
    }

    @Transactional
    public Issued issue(UUID app, String label, String requestId) {
        if (label == null || label.isBlank() || label.indexOf(0) >= 0 || label.codePointCount(0, label.length()) > 80) {
            throw new ApiException(400, "INVALID_REQUEST", "凭证名称须包含 1 到 80 个字符");
        }
        requireEnabled(app);
        var result = insert(app, label.strip());
        catalog.audit(null, app, requestId, "ISSUE_CREDENTIAL", "SUCCESS",
                Map.of("credentialId", result.credential().id()));
        return result;
    }

    @Transactional
    public Issued rotate(UUID app, UUID credential, String requestId) {
        requireEnabled(app);
        var previous = requireActive(app, credential);
        markRevoked(app, credential);
        var result = insert(app, previous.label());
        catalog.audit(null, app, requestId, "ROTATE_CREDENTIAL", "SUCCESS",
                Map.of("credentialId", credential, "newCredentialId", result.credential().id()));
        return result;
    }

    @Transactional
    public Credential revoke(UUID app, UUID credential, String requestId) {
        application(app, true);
        var current = find(app, credential);
        if (current.revokedAt() != null) return current;
        var revoked = markRevoked(app, credential);
        catalog.audit(null, app, requestId, "REVOKE_CREDENTIAL", "SUCCESS", Map.of("credentialId", credential));
        return revoked;
    }

    private boolean application(UUID app, boolean lock) {
        return jdbc.sql("SELECT enabled FROM ai_application WHERE id=:app AND tenant_key='local'" + (lock ? " FOR UPDATE" : ""))
                .param("app", app).query(Boolean.class).optional()
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "应用不存在"));
    }

    private void requireEnabled(UUID app) {
        if (!application(app, true)) {
            throw new ApiException(409, "STATE_CONFLICT", "请先启用应用");
        }
    }

    private Credential requireActive(UUID app, UUID id) {
        var current = find(app, id);
        if (current.revokedAt() != null) throw new ApiException(409, "STATE_CONFLICT", "凭证已撤销");
        return current;
    }

    private Credential find(UUID app, UUID id) {
        return jdbc.sql("SELECT " + FIELDS + " FROM application_credential WHERE id=:id AND application_id=:app")
                .param("id", id).param("app", app).query(ApplicationCredentials::credential).optional()
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "凭证不存在"));
    }

    private Credential markRevoked(UUID app, UUID id) {
        return jdbc.sql("UPDATE application_credential SET revoked_at=clock_timestamp() "
                        + "WHERE id=:id AND application_id=:app RETURNING " + FIELDS)
                .param("id", id).param("app", app).query(ApplicationCredentials::credential).single();
    }

    private Issued insert(UUID app, String label) {
        UUID id = UUID.randomUUID();
        byte[] entropy = new byte[32];
        RANDOM.nextBytes(entropy);
        String secret = "lma_" + id + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        var record = jdbc.sql("""
                INSERT INTO application_credential(id, application_id, label, secret_digest)
                VALUES (:id, :app, :label, :digest) RETURNING
                """ + FIELDS).param("id", id).param("app", app).param("label", label).param("digest", digest(secret))
                .query(ApplicationCredentials::credential).single();
        return new Issued(record, secret);
    }

    private static Credential credential(ResultSet rs, int row) throws SQLException {
        var revoked = rs.getTimestamp("revoked_at");
        return new Credential(rs.getObject("id", UUID.class), rs.getString("label"),
                rs.getTimestamp("created_at").toInstant(), revoked == null ? null : revoked.toInstant());
    }

    private static byte[] digest(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required", unavailable);
        }
    }
}
