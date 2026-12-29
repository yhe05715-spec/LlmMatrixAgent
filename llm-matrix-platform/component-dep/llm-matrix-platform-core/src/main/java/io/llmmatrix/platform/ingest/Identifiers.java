package io.llmmatrix.platform.ingest;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class Identifiers {
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_])[A-Za-z0-9_]+(?:[.-][A-Za-z0-9_]+)*(?![A-Za-z0-9_])");
    private static final Pattern TECHNICAL = Pattern.compile(
            "[0-9]{3,}|0[xX][0-9a-fA-F]+|(?=.*[A-Za-z])[A-Za-z0-9]+(?:[._-][A-Za-z0-9]+)+"
                    + "|[A-Za-z]+[0-9][A-Za-z0-9]*|[A-Za-z]+[a-z][A-Z][a-zA-Z0-9]*|[A-Z][A-Z0-9]{2,}");
    private static final Set<String> PUSH_FIELDS = Set.of(
            "alias", "audience", "cid", "custom", "device", "extras", "message", "notification",
            "options", "registration", "tag", "upload");
    private static final Set<String> COMMON = Set.of(
            "all", "android", "api", "app", "auth", "curl", "html", "http", "https", "ios",
            "json", "sdk", "uri", "url", "utf", "xml");

    private Identifiers() {
    }

    public static List<String> extract(String input) {
        return extract(input, true);
    }

    public static List<String> extractTechnical(String input) {
        return extract(input, false);
    }

    private static List<String> extract(String input, boolean includePushFields) {
        return TOKEN.matcher(input).results()
                .map(match -> match.group())
                .filter(token -> token.length() <= 128)
                .filter(token -> isTechnical(token, includePushFields))
                .map(token -> token.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }

    // Index field names as well as qualified paths. Never weaken a fully qualified query.
    static List<String> indexTerms(String content) {
        var terms = new java.util.LinkedHashSet<>(extract(content));
        for (String path : List.copyOf(terms)) {
            String leaf = path.substring(path.lastIndexOf('.') + 1);
            if (leaf.matches("[a-z][a-z0-9_]*")) terms.add(leaf);
        }
        return List.copyOf(terms);
    }

    private static boolean isTechnical(String token, boolean includePushFields) {
        String lower = token.toLowerCase(Locale.ROOT);
        return (includePushFields && PUSH_FIELDS.contains(lower)) || !COMMON.contains(lower) && TECHNICAL.matcher(token).matches();
    }
}