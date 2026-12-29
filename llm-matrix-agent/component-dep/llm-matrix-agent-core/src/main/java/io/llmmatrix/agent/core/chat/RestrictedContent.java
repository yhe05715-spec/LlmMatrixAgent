package io.llmmatrix.agent.core.chat;

import java.text.Normalizer;
import java.util.regex.Pattern;

final class RestrictedContent {

    private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");
    private static final Pattern RESTRICTED = Pattern.compile(
            "(?i)\\bprivate-test\\b"
                    + "|-----BEGIN (?:[A-Z ]+ )?PRIVATE KEY-----"
                    + "|\\b(?:Bearer|Basic)\\s+[\\w.+=/-]{8,}"
                    + "|\\b(?:sk|gh[pousr]|github_pat|xox[baprs])[-_][a-z0-9_-]{8,}"
                    + "|\\bAKIA[A-Z0-9]{16}\\b"
                    + "|(?:api[-_ ]?key|app[-_ ]?key|app[-_ ]?secret|access[-_ ]?token|master[-_ ]?secret|password"
                    + "|(?:私有|内部)?(?:密钥|口令|密码|令牌))\\s*[\"']?\\s*[:=：]\\s*[\"']?[\\w+./=-]{6,}"
                    + "|\\b(?:jdbc:[a-z0-9]+|internal[\\s_-]+(?:only|logs?)|confidential)\\b"
                    + "|内部(?:服务器)?日志|内网日志|生产(?:环境)?日志|仅供内部|内部机密|禁止外发"
                    + "|(?:https?://)?(?:[\\w.-]+\\.(?:internal|local)|localhost)(?=[:/\\s]|$)"
                    + "|(?<![\\d.])(?:10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|(?:192\\.168|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3})(?![\\d.])"
                    + "|(?:^|\\R)\\s*(?:\\d{4}-\\d{2}-\\d{2}[T ][\\d:.]+[^\\r\\n]*\\b(?:ERROR|WARN|INFO|DEBUG|TRACE)\\b"
                    + "|(?:Caused by:|at\\s+[\\w.$]+\\().*)");

    private RestrictedContent() {
    }

    static boolean detected(String text) {
        String normalized = INVISIBLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).replaceAll("");
        return RESTRICTED.matcher(normalized).find();
    }
}
