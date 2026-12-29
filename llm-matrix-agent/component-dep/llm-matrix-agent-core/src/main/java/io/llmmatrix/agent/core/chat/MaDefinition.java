package io.llmmatrix.agent.core.chat;

import io.llmmatrix.agent.core.client.KnowledgeClient.Evidence;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Objects;
import java.util.Properties;
import java.util.regex.Pattern;

/** Scoped to MA. Recognize whole definition clauses, not arbitrary substrings or field names. */
final class MaDefinition {
    private static final Properties PRODUCT = load();
    private static final String EN = PRODUCT.getProperty("name.en");
    private static final String ZH = PRODUCT.getProperty("name.zh");
    private static final String ALIAS = Pattern.quote(PRODUCT.getProperty("alias"));
    private static final String NAME = "(?:EngageLab\\s*)?(?:" + ALIAS + "|"
            + Pattern.quote(EN) + "|" + Pattern.quote(ZH) + ")";
    private static final Pattern BARE = Pattern.compile(ALIAS, Pattern.CASE_INSENSITIVE);
    private static final Pattern CHINESE = Pattern.compile("(?:请问\\s*)?(?:什么是\\s*" + NAME
            + "|" + NAME + "\\s*(是什么|是做什么的|能做什么|有什么用|是什么产品))(?:呢|呀|啊)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern INTRO_ZH = Pattern.compile(
            "(?:请问\\s*)?(?:(?:请|麻烦|能否|可以)?(?:帮我|给我)?(?:简单|简要)?介绍(?:一下|下)?\\s*"
                    + NAME + "(?:吗)?|" + NAME + "\\s*(?:是什么意思|什么意思|指的是什么|指什么|是干嘛的|是干什么的|的?产品介绍|的?全称是什么))(?:呢|呀|啊)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHOICE = Pattern.compile(
            "(?:我想了解|想了解|了解|看看)?(?:产品用途|用途|产品介绍|能做什么|有什么用|是干嘛的|是什么意思|第一个|前者)"
                    + "|(?:product overview|purpose|the first one|what does it do)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENGLISH = Pattern.compile("(?:what is " + NAME + "|what does "
            + NAME + " (?:do|stand for)|what is " + NAME + " used for|(?:please )?(?:introduce|explain) "
            + NAME + "|what['’]s " + NAME + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEFINITION_BODY = Pattern.compile(
            "(?:营销自动化.{0,12}(?:平台|产品|工具|解决方案)|marketing automation (?:platform|solution|tool))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CAPABILITY = Pattern.compile("旅程|触达|渠道|journey|channel|engagement",
            Pattern.CASE_INSENSITIVE);

    private MaDefinition() {}

    private static Properties load() {
        var terms = new Properties();
        try (var reader = new InputStreamReader(Objects.requireNonNull(
                MaDefinition.class.getResourceAsStream("/ma-product.properties")), StandardCharsets.UTF_8)) {
            terms.load(reader);
            for (String key : new String[]{"alias","name.en","name.zh","overview.path"}) {
                if (terms.getProperty(key,"").isBlank()) throw new IllegalStateException("Missing MA setting: " + key);
            }
            return terms;
        } catch (IOException e) { throw new IllegalStateException("Cannot read MA vocabulary",e); }
    }

    private static String clean(String text) {
        return Normalizer.normalize(text,Normalizer.Form.NFKC).strip()
                .replaceAll("\\s+"," ").replaceFirst("[?!.。]+$","").strip();
    }

    static boolean bare(String question) {
        return BARE.matcher(clean(question)).matches();
    }

    static boolean purposeReply(String question) {
        return CHOICE.matcher(clean(question)).matches();
    }

    static String purposeQuery(String question) {
        boolean chinese = question.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
        return chinese ? EN + " " + ZH + "是什么？" : "What is " + EN + "?";
    }

    static String retrievalText(String question) {
        String text = clean(question);
        var zh = CHINESE.matcher(text);
        if (zh.matches()) return EN + " " + ZH + Objects.requireNonNullElse(zh.group(1),"是什么") + "？";
        if (INTRO_ZH.matcher(text).matches() || ENGLISH.matcher(text).matches()) return purposeQuery(text);
        return null;
    }

    static boolean supportsDefinition(Evidence item) {
        if (item == null || item.sourceUrl() == null || item.title() == null
                || item.section() == null || item.content() == null) return false;
        URI uri;
        try { uri = URI.create(item.sourceUrl()); }
        catch (IllegalArgumentException malformed) { return false; }
        String path = PRODUCT.getProperty("overview.path");
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"www.engagelab.com".equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || !(path.equals(uri.getPath()) || ("/zh_CN" + path).equals(uri.getPath()))) return false;
        if (!item.section().equals(item.title()) && !item.section().matches("(?i).*(产品概览|产品介绍|产品简介|introduction|what is automation)$"))
            return false;
        return item.content().lines().map(String::strip).filter(line -> !line.startsWith("#"))
                .anyMatch(line -> DEFINITION_BODY.matcher(line).find() && CAPABILITY.matcher(line).find());
    }
}
