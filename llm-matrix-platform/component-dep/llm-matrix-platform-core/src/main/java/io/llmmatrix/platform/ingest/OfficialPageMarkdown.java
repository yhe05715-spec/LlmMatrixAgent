package io.llmmatrix.platform.ingest;

import io.llmmatrix.platform.api.ApiException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

final class OfficialPageMarkdown {
    private static final String DISCARD = "script, style, noscript, nav, header, footer, aside, form, iframe, "
            + "object, embed, template, svg, canvas, button, input, select, [hidden], [aria-hidden=true], "
            + "[role=navigation], .breadcrumb, .content-meta, .table-of-contents, .toc, "
            + ".header-anchor, .anchorjs-link, .copy-button";
    private static final String HEADINGS = "h1,h2,h3,h4,h5,h6";
    private static final Pattern ANCHOR = Pattern.compile("[\\p{L}\\p{N}_-][\\p{L}\\p{M}\\p{N}._:：、，（）-]{0,191}");
    private static final Pattern LANGUAGE = Pattern.compile("language-([A-Za-z0-9_+-]{1,24})");
    private static final Pattern SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern BACKTICKS = Pattern.compile("`+");

    private OfficialPageMarkdown() {}

    static Extracted extract(URI uri, OfficialPageFetcher.Page page) {
        var input = new ByteArrayInputStream(page.body());
        try {
            var html = Jsoup.parse(input, page.charset(), uri.toASCIIString(), Parser.htmlParser().setMaxDepth(128));
            html.select(DISCARD).remove();
            Element article = html.selectFirst("#article-content-warp, #article-content-wrap");
            if (article == null) {
                article = html.selectFirst("main article, article");
            }
            if (article == null) {
                throw emptyBody();
            }
            Element heading = article.selectFirst("h1");
            if (heading == null) {
                heading = html.selectFirst(".article-content-box > h1");
            }
            String title = heading == null ? html.title().strip() : heading.text().strip();
            Element body = article.clone();
            body.select(HEADINGS).remove();
            if (title.isBlank() || body.text().isBlank()) {
                throw emptyBody();
            }
            var markdown = new StringBuilder();
            if (heading == null || !heading.parents().contains(article)) {
                appendBlock(markdown, "# " + escape(title));
            }
            blocks(article, uri, markdown);
            return new Extracted(title, markdown.toString().strip() + "\n");
        } catch (IOException malformed) {
            throw emptyBody();
        }
    }

    private static void blocks(Element parent, URI uri, StringBuilder markdown) {
        for (Node node : parent.childNodes()) {
            if (!(node instanceof Element child)) {
                if (node instanceof TextNode text && !text.isBlank()) {
                    markdown.append(escape(space(text.getWholeText())));
                }
                continue;
            }
            switch (child.normalName()) {
                case "h1", "h2", "h3", "h4", "h5", "h6" -> appendBlock(markdown, heading(child, uri));
                case "p", "figcaption", "dt", "dd" -> appendBlock(markdown, inline(child));
                case "pre" -> appendBlock(markdown, codeBlock(child));
                case "table" -> appendBlock(markdown, table(child));
                case "ul", "ol" -> appendBlock(markdown, list(child, uri));
                case "blockquote" -> appendBlock(markdown, flow(child, uri).replaceAll("(?m)^", "> "));
                case "div", "section", "figure", "article", "main", "details", "summary", "dl" -> {
                    appendBlock(markdown, flow(child, uri));
                }
                default -> appendInline(child, markdown, false);
            }
        }
    }

    private static String flow(Element element, URI uri) {
        var result = new StringBuilder();
        blocks(element, uri, result);
        return result.toString().strip();
    }

    private static String heading(Element element, URI uri) {
        String label = inline(element);
        if (label.isEmpty()) {
            return "";
        }
        String id = element.id();
        var owner = element.ownerDocument();
        if (owner != null && ANCHOR.matcher(id).matches() && owner.getElementById(id) == element) {
            label = "[" + label + "](#" + id + ")";
        }
        String line = "#".repeat(element.normalName().charAt(1) - '0') + " " + label;
        // Keep an overview of sibling steps together even when their bodies span many chunks.
        if ("h2".equals(element.normalName())) {
            List<String> children = new ArrayList<>();
            for (Element next = element.nextElementSibling(); next != null; next = next.nextElementSibling()) {
                if (next.is("h1,h2")) break;
                if (next.is("h3") && !next.text().isBlank()) children.add(escape(space(next.text())));
            }
            if (children.size() >= 2) {
                String prefix = uri.getPath().startsWith("/zh_CN/") ? "本节目录：" : "In this section: ";
                line += "\n\n" + prefix + String.join(" · ", children);
            }
        }
        return line;
    }

    private static String list(Element list, URI uri) {
        String marker = list.normalName().equals("ol") ? "1. " : "- ";
        List<String> items = new ArrayList<>();
        for (Element child : list.children()) {
            if (child.normalName().equals("li")) {
                String text = flow(child, uri);
                if (!text.isEmpty()) {
                    items.add(marker + text.replace("\n", "\n" + " ".repeat(marker.length())));
                }
            }
        }
        return String.join("\n", items);
    }

    private static String table(Element table) {
        var rows = new ArrayList<List<String>>();
        boolean hasHeader = false;
        for (Element group : table.children()) {
            List<Element> entries = switch (group.normalName()) {
                case "thead", "tbody", "tfoot" -> group.children();
                case "tr" -> List.of(group);
                default -> List.of();
            };
            for (Element row : entries) {
                if (!row.normalName().equals("tr")) {
                    continue;
                }
                List<String> cells = new ArrayList<>();
                for (Element cell : row.children()) {
                    if (cell.normalName().equals("th") || cell.normalName().equals("td")) {
                        if (rows.isEmpty() && cell.normalName().equals("th")) {
                            hasHeader = true;
                        }
                        cells.add(inline(cell, true));
                    }
                }
                if (!cells.isEmpty()) {
                    rows.add(cells);
                }
            }
        }
        int width = rows.stream().mapToInt(List::size).max().orElse(0);
        if (width == 0) {
            return "";
        }
        var markdown = new StringBuilder();
        appendRow(markdown, hasHeader ? rows.removeFirst() : List.of(), width);
        appendRow(markdown, Collections.nCopies(width, "---"), width);
        for (List<String> row : rows) {
            appendRow(markdown, row, row.size());
        }
        return markdown.toString().stripTrailing();
    }

    private static void appendRow(StringBuilder markdown, List<String> row, int width) {
        markdown.append("|");
        for (int column = 0; column < width; column++) {
            markdown.append(" ").append(column < row.size() ? row.get(column) : "").append(" |");
        }
        markdown.append("\n");
    }

    private static String codeBlock(Element pre) {
        String code = pre.wholeText();
        Element child = pre.selectFirst("code");
        String language = "";
        if (child != null) {
            for (String cssClass : child.classNames()) {
                var match = LANGUAGE.matcher(cssClass);
                if (match.matches()) {
                    language = match.group(1);
                    break;
                }
            }
        }
        String fence = fence(code, 3);
        return fence + language + "\n" + code + (code.endsWith("\n") ? "" : "\n") + fence;
    }

    private static String inline(Element parent) {
        return inline(parent, false);
    }

    private static String inline(Element parent, boolean tableCell) {
        var text = new StringBuilder();
        inlineChildren(parent, text, tableCell);
        return space(text.toString()).strip();
    }

    private static void inlineChildren(Element parent, StringBuilder text, boolean tableCell) {
        for (Node child : parent.childNodes()) {
            if (child instanceof TextNode visible) {
                text.append(escape(space(visible.getWholeText())));
            } else if (child instanceof Element element) {
                appendInline(element, text, tableCell);
            }
        }
    }

    private static void appendInline(Element child, StringBuilder text, boolean tableCell) {
        switch (child.normalName()) {
            case "img" -> text.append(escape(space(child.attr("alt"))));
            case "br" -> text.append(" ");
            case "code" -> {
                String value = space(child.wholeText()).strip();
                if (!value.isEmpty()) {
                    String fence = fence(value, 1);
                    text.append(fence).append(" ").append(tableCell ? value.replace("|", "\\|") : value)
                            .append(" ").append(fence);
                }
            }
            default -> inlineChildren(child, text, tableCell);
        }
    }

    private static String fence(String code, int minimum) {
        var runs = BACKTICKS.matcher(code);
        int size = minimum;
        while (runs.find()) {
            size = Math.max(size, runs.group().length() + 1);
        }
        return "`".repeat(size);
    }

    private static void appendBlock(StringBuilder markdown, String block) {
        if (!block.isBlank()) {
            if (!markdown.isEmpty() && markdown.charAt(markdown.length() - 1) != '\n') {
                markdown.append("\n\n");
            }
            markdown.append(block).append("\n\n");
        }
    }

    private static String space(String value) {
        return SPACE.matcher(value).replaceAll(" ");
    }

    private static String escape(String value) {
        var escaped = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if ("\\`*_{}[]<>&#!|~>".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }

    private static ApiException emptyBody() {
        return new ApiException(400, "EMPTY_PAGE_CONTENT", "网页无可用的静态正文，请上传 Markdown");
    }

    record Extracted(String title, String markdown) {}
}
