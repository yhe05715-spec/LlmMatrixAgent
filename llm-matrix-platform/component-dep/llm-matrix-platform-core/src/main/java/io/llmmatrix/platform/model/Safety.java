package io.llmmatrix.platform.model;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class Safety {
    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    private static final Pattern RESTRICTED = Pattern.compile("""
            -----BEGIN\\s+(?:[A-Z]+\\s+)*PRIVATE\\s+KEY-----
            | \\b(?:sk-(?:proj-)?[a-z0-9_-]{12,}|gh[pousr]_[a-z0-9]{16,}|github_pat_[a-z0-9_]{16,}|AKIA[A-Z0-9]{16})\\b
            | \\b(?:bearer|basic)\\s+[a-z0-9_+/=-]{16,}\\b
            | (?:内部日志|内网日志|生产日志|仅供内部|内部机密|禁止外发
                | \\b(?:internal[\\s_-]+(?:only|logs?)|confidential)\\b)
            """, Pattern.CASE_INSENSITIVE | Pattern.COMMENTS);
    private static final Pattern CREDENTIAL_ASSIGNMENT = Pattern.compile("""
            (?:\\b(?:[a-z0-9_-]{1,48}[_-])?(?:api[\\s_-]?key|app[\\s_-]?key|access[\\s_-]?token|client[\\s_-]?secret
                |master[\\s_-]?secret|secret[\\s_-]?key|password|authorization)\\b|密钥|密码)
                ["'`]?\\s*[:=：]\\s*["'`]?([a-z0-9_+./=-]{8,})
            """, Pattern.CASE_INSENSITIVE | Pattern.COMMENTS);
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "your[_-]?(?:(?:app|api)[_-]?key|(?:client|master)[_-]?secret|access[_-]?token|password)",
            Pattern.CASE_INSENSITIVE);

    private Safety() {}

    public static boolean restricted(String text) {
        if (text == null) {
            return false;
        }
        String normalized = INVISIBLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
        if (RESTRICTED.matcher(normalized).find()) {
            return true;
        }
        var assignments = CREDENTIAL_ASSIGNMENT.matcher(normalized);
        while (assignments.find()) {
            if (!PLACEHOLDER.matcher(assignments.group(1)).matches()) {
                return true;
            }
        }
        return false;
    }
}
