package io.llmmatrix.platform.ingest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.text.TextContentRenderer;
import org.springframework.stereotype.Component;

@Component
public final class MarkdownSplitter {
    static final String PROFILE = "commonmark-0.24.0-gfm-qwen3-byte-budget-v1";
    static final int TARGET = 512;
    static final int HARD_LIMIT = 768;
    static final int MAX_CHUNKS = 4096;
    private static final int MAX_PREFIX = 192;
    private static final Pattern LINE_BREAK = Pattern.compile("\r\n|\r|\n");
    private static final Pattern BREAK = Pattern.compile("[。！？；.!?;]+\\s*|\\r\\n|[\\r\\n]");
    private final Parser parser = Parser.builder().extensions(List.of(TablesExtension.create()))
            .includeSourceSpans(IncludeSourceSpans.BLOCKS).build();
    private final TextContentRenderer headingRenderer = TextContentRenderer.builder().build();

    public List<Piece> split(String title, String markdown) {
        Source source = new Source(markdown);
        List<Piece> pieces = new ArrayList<>();
        String[] headings = new String[6];
        Section section = new Section(source, pieces, title, "正文");
        for (Node node = parser.parse(markdown).getFirstChild(); node != null; node = node.getNext()) {
            List<SourceSpan> spans = node.getSourceSpans();
            if (spans.isEmpty()) {
                continue;
            }
            if (node instanceof Heading heading) {
                section.flush();
                int index = heading.getLevel() - 1;
                String label = headingRenderer.render(heading).strip();
                // A generated same-page anchor is navigation metadata, not a section name.
                if (heading.getFirstChild() instanceof org.commonmark.node.Link link
                        && link.getNext() == null && link.getDestination().startsWith("#")
                        && link.getFirstChild() instanceof org.commonmark.node.Text text
                        && text.getNext() == null) {
                    label = text.getLiteral().strip();
                }
                headings[index] = label.isEmpty() ? "标题" : label;
                Arrays.fill(headings, index + 1, headings.length, null);
                String path = String.join(" > ", Arrays.stream(headings).filter(Objects::nonNull).toList());
                section = new Section(source, pieces, title, path);
            }
            section.add(node);
        }
        section.flush();
        if (pieces.isEmpty()) {
            throw new SplitFailure("NO_MARKDOWN_CONTENT");
        }
        return List.copyOf(pieces);
    }

    // Qwen3's byte-level BPE cannot produce more tokens than input UTF-8 bytes.
    // The byte budget is conservative for multilingual text and does not depend on a remote tokenizer.
    static int upperBound(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String prefix(String title, String section) {
        return trimToBytes(title, 72) + "\n" + trimToBytes(section, MAX_PREFIX - 75) + "\n\n";
    }

    private static String trimToBytes(String text, int budget) {
        if (upperBound(text) <= budget) {
            return text;
        }
        int end = hardEnd(text, 0, text.length(), budget - 3);
        return text.substring(0, end) + "…";
    }

    private static int hardEnd(String text, int start, int end, int budget) {
        int offset = start;
        while (offset < end) {
            int character = text.codePointAt(offset);
            int bytes = character < 0x80 ? 1 : character < 0x800 ? 2 : character < 0x10000 ? 3 : 4;
            if (bytes > budget) {
                break;
            }
            budget -= bytes;
            offset += Character.charCount(character);
        }
        return offset;
    }

    private static final class Section {
        private final Source source;
        private final List<Piece> pieces;
        private final String path;
        private final String prefix;
        private final int target;
        private final int limit;
        private int rangeStart = -1;
        private int rangeEnd;

        Section(Source source, List<Piece> pieces, String title, String path) {
            this.source = source;
            this.pieces = pieces;
            this.path = path;
            this.prefix = prefix(title, path);
            this.target = TARGET - upperBound(prefix);
            this.limit = HARD_LIMIT - upperBound(prefix);
        }

        void add(Node node) {
            List<SourceSpan> spans = node.getSourceSpans();
            if (spans.isEmpty()) {
                return;
            }
            int first = spans.getFirst().getLineIndex();
            int last = spans.getLast().getLineIndex();
            int start = source.start(first);
            int end = source.end(last);
            if (upperBound(source.text().substring(start, end)) <= limit) {
                addRange(start, end);
                return;
            }
            if (node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock) {
                throw new SplitFailure("CODE_BLOCK_TOO_LARGE_LINE_" + (first + 1));
            }
            if (node instanceof TableBlock table) {
                flush();
                splitTable(table, first, last);
                return;
            }
            if (hasProtectedBlock(node)) {
                flush();
                for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
                    add(child);
                }
                return;
            }
            splitProse(start, end);
        }

        private static boolean hasProtectedBlock(Node node) {
            for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
                if (child instanceof FencedCodeBlock || child instanceof IndentedCodeBlock
                        || child instanceof TableBlock || hasProtectedBlock(child)) {
                    return true;
                }
            }
            return false;
        }

        private void splitProse(int start, int end) {
            int cursor = start;
            while (cursor < end) {
                int preferredEnd = hardEnd(source.text(), cursor, end, target);
                int hardEnd = hardEnd(source.text(), cursor, end, limit);
                if (hardEnd == end) {
                    addRange(cursor, end);
                    return;
                }
                Matcher stops = BREAK.matcher(source.text()).region(cursor, hardEnd);
                int next = preferredEnd;
                while (stops.find()) {
                    if (stops.end() > cursor && upperBound(source.text().substring(cursor, stops.end())) >= target / 2) {
                        next = stops.end();
                        if (next >= preferredEnd) {
                            break;
                        }
                    }
                }
                addRange(cursor, next);
                cursor = next;
            }
        }

        private void splitTable(TableBlock table, int first, int last) {
            // The head has the header row, while the Markdown delimiter follows it.
            if (!(table.getFirstChild() instanceof TableHead)) {
                throw new SplitFailure("TABLE_HEADER_TOO_LARGE_LINE_" + (first + 1));
            }
            int delimiter = first + 1;
            if (delimiter >= last) {
                throw new SplitFailure("TABLE_HEADER_TOO_LARGE_LINE_" + (first + 1));
            }
            String header = source.text().substring(source.start(first), source.start(delimiter + 1));
            if (upperBound(header) >= limit) {
                throw new SplitFailure("TABLE_HEADER_TOO_LARGE_LINE_" + (first + 1));
            }
            int startRow = delimiter + 1;
            for (int row = startRow; row <= last; row++) {
                String rowText = source.text().substring(source.start(row), source.end(row));
                if (upperBound(header) + upperBound(rowText) > limit) {
                    throw new SplitFailure("TABLE_ROW_TOO_LARGE_LINE_" + (row + 1));
                }
                String combined = source.text().substring(source.start(startRow), source.end(row));
                if (row > startRow && upperBound(header) + upperBound(combined) > target) {
                    emit(header + source.text().substring(source.start(startRow), source.end(row - 1)),
                            startRow + 1, row);
                    startRow = row;
                }
            }
            emit(header + source.text().substring(source.start(startRow), source.end(last)), startRow + 1, last + 1);
        }

        private void addRange(int start, int end) {
            if (rangeStart >= 0 && upperBound(source.text().substring(rangeStart, end)) > target) {
                flush();
            }
            if (rangeStart < 0) {
                rangeStart = start;
            }
            rangeEnd = end;
        }

        void flush() {
            if (rangeStart >= 0) {
                emit(source.text().substring(rangeStart, rangeEnd),
                        source.lineAt(rangeStart), source.lineAt(rangeEnd - 1));
                rangeStart = -1;
            }
        }

        private void emit(String content, int startLine, int endLine) {
            if (content.isBlank()) {
                return;
            }
            if (pieces.size() == MAX_CHUNKS) {
                throw new SplitFailure("TOO_MANY_CHUNKS");
            }
            String embeddingText = prefix + content;
            if (upperBound(embeddingText) > HARD_LIMIT) {
                throw new SplitFailure("CHUNK_TOO_LARGE_LINE_" + startLine);
            }
            pieces.add(new Piece(path, content, embeddingText, startLine, endLine, Identifiers.indexTerms(content)));
        }
    }

    private record Source(String text, int[] starts, int[] ends) {
        Source(String text) {
            this(text, offsets(text, true), offsets(text, false));
        }

        int start(int lineIndex) {
            return starts[lineIndex];
        }

        int end(int lineIndex) {
            return ends[lineIndex];
        }

        int lineAt(int offset) {
            int index = Arrays.binarySearch(starts, offset);
            return index >= 0 ? index + 1 : -index - 1;
        }

        private static int[] offsets(String text, boolean starts) {
            List<Integer> offsets = new ArrayList<>();
            if (starts) {
                offsets.add(0);
            }
            Matcher breaks = LINE_BREAK.matcher(text);
            while (breaks.find()) {
                offsets.add(starts ? breaks.end() : breaks.start());
            }
            if (!starts) {
                offsets.add(text.length());
            }
            return offsets.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    public record Piece(String section, String content, String embeddingText, int startLine, int endLine,
                        List<String> identifiers) {
    }

    static final class SplitFailure extends RuntimeException {
        SplitFailure(String code) {
            super(code);
        }
    }
}