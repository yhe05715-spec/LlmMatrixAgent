package io.llmmatrix.platform.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MarkdownSplitterTest {
    private final MarkdownSplitter splitter = new MarkdownSplitter();

    @Test
    void preservesHeadingTreeCodeAndOriginalLineRanges() {
        String markdown = "# 推送 API\r\n\r\n## 参数\r\n\r\n设置 registration_id。\r\n\r\n"
                + "\u0060\u0060\u0060json\r\n{\"registration_id\": \"device-123\"}\r\n\u0060\u0060\u0060\r\n";
        var pieces = splitter.split("标题", markdown);
        var section = pieces.getLast();

        assertThat(section.section()).isEqualTo("推送 API > 参数");
        assertThat(section.startLine()).isEqualTo(3);
        assertThat(section.endLine()).isEqualTo(9);
        assertThat(section.content()).isEqualTo(markdown.substring(markdown.indexOf("##")).stripTrailing());
        assertThat(section.embeddingText()).startsWith("标题\n推送 API > 参数\n\n");
        assertThat(section.identifiers()).contains("registration_id");
    }

    @Test
    void splitsTablesByOriginalRowsAndRepeatsHeader() {
        String header = "| ID | 值 |\n| --- | --- |\n";
        StringBuilder table = new StringBuilder(header);
        for (int row = 1; row <= 18; row++) {
            table.append("| ").append(row).append(" | ").append("内容".repeat(20)).append(" |\n");
        }
        var pieces = splitter.split("表格", table.toString());

        assertThat(pieces).hasSizeGreaterThan(1).allSatisfy(piece -> {
            assertThat(piece.content()).startsWith(header);
            assertThat(MarkdownSplitter.upperBound(piece.embeddingText())).isLessThanOrEqualTo(MarkdownSplitter.HARD_LIMIT);
        });
        assertThat(pieces.getFirst().startLine()).isEqualTo(3);
        assertThat(pieces.getLast().endLine()).isEqualTo(20);
        assertThat(pieces.stream().map(piece -> piece.content().substring(header.length()))
                .reduce((first, second) -> first + "\n" + second))
                .contains(table.substring(header.length()).stripTrailing());
    }

    @Test
    void rejectsSingleOversizedCodeBlockAndTableRowWithLineNumbers() {
        String fence = "\u0060\u0060\u0060";
        assertThatThrownBy(() -> splitter.split("标题", "# 代码\n\n" + fence + "\n" + "x".repeat(800) + "\n" + fence))
                .hasMessage("CODE_BLOCK_TOO_LARGE_LINE_3");
        assertThatThrownBy(() -> splitter.split("标题", "| 名称 |\n| --- |\n| " + "x".repeat(800) + " |\n"))
                .hasMessage("TABLE_ROW_TOO_LARGE_LINE_3");
    }

    @Test
    void splitsLongMultilingualSentencesWithoutDroppingCharacters() {
        String paragraph = "测试😀".repeat(320);
        var pieces = splitter.split("很长的标题".repeat(70), paragraph);

        assertThat(pieces).hasSizeGreaterThan(1).allSatisfy(piece -> {
            assertThat(piece.startLine()).isEqualTo(1);
            assertThat(piece.endLine()).isEqualTo(1);
            assertThat(MarkdownSplitter.upperBound(piece.embeddingText())).isLessThanOrEqualTo(MarkdownSplitter.HARD_LIMIT);
        });
        assertThat(String.join("", pieces.stream().map(MarkdownSplitter.Piece::content).toList()))
                .isEqualTo(paragraph);
    }

    @Test
    void identifiersPreserveTechnicalPunctuationAndSkipGenericAcronyms() {
        assertThat(Identifiers.extract("ExampleServiceRegistry")).containsExactly("exampleserviceregistry");
        assertThat(Identifiers.indexTerms("options.retry_delay")).contains("options.retry_delay", "retry_delay");
        assertThat(Identifiers.extract("options.retry_delay")).containsExactly("options.retry_delay");
        assertThat(Identifiers.extract("API 1001，Registration_ID registration_id jpush.send cid sendPush HTTP audience"))
                .containsExactly("1001", "registration_id", "jpush.send", "cid", "sendpush", "audience");
    }
}