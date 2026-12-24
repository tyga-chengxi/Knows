package com.ruoyi.knows.utils;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：ScoreBlockParser（评分块定位、评分/建议提取与正文剥离）
 */
class ScoreBlockParserTest {

    @Test
    void findSeparatorReturnsIndexOrMinusOne() {
        assertThat(ScoreBlockParser.findSeparator(null)).isEqualTo(-1);
        assertThat(ScoreBlockParser.findSeparator("")).isEqualTo(-1);
        assertThat(ScoreBlockParser.findSeparator("正常回答内容")).isEqualTo(-1);

        String full = "回答正文\n" + ScoreBlockParser.SEPARATOR + "\n评分：8.0/10";
        assertThat(ScoreBlockParser.findSeparator(full)).isEqualTo(5);
    }

    @Test
    void parseScoreSupportsChineseAndEnglishColons() {
        assertThat(ScoreBlockParser.parseScore("评分：7.5/10\n建议：补充锁升级细节"))
                .isEqualByComparingTo(new BigDecimal("7.5"));
        assertThat(ScoreBlockParser.parseScore("评分: 8/10"))
                .isEqualByComparingTo(new BigDecimal("8.0"));
        assertThat(ScoreBlockParser.parseScore("评分：10.0/10"))
                .isEqualByComparingTo(new BigDecimal("10.0"));
    }

    @Test
    void parseScoreReturnsNullWhenMissingOrMalformed() {
        assertThat(ScoreBlockParser.parseScore(null)).isNull();
        assertThat(ScoreBlockParser.parseScore("")).isNull();
        assertThat(ScoreBlockParser.parseScore("评分：优秀")).isNull();
        assertThat(ScoreBlockParser.parseScore("总分 7.5")).isNull();
    }

    @Test
    void parseSuggestionTrimsAndTruncatesAt1000Chars() {
        assertThat(ScoreBlockParser.parseSuggestion("建议：  多结合线上排障案例说明  \n下一行"))
                .isEqualTo("多结合线上排障案例说明");
        assertThat(ScoreBlockParser.parseSuggestion("建议: 补齐异常兜底"))
                .isEqualTo("补齐异常兜底");
        assertThat(ScoreBlockParser.parseSuggestion(null)).isNull();
        assertThat(ScoreBlockParser.parseSuggestion("没有建议行")).isNull();

        String longSuggestion = "a".repeat(1200);
        String parsed = ScoreBlockParser.parseSuggestion("建议：" + longSuggestion);
        assertThat(parsed).hasSize(1000).isEqualTo("a".repeat(1000));
    }

    @Test
    void stripScoreBlockRemovesSeparatorAndTrailingContent() {
        String full = "回答很清晰，层次分明。\n" + ScoreBlockParser.SEPARATOR + "\n评分：8.5/10\n建议：继续保持";
        assertThat(ScoreBlockParser.stripScoreBlock(full)).isEqualTo("回答很清晰，层次分明。\n");

        assertThat(ScoreBlockParser.stripScoreBlock("无评分块的纯正文")).isEqualTo("无评分块的纯正文");
        assertThat(ScoreBlockParser.stripScoreBlock("")).isEmpty();
        assertThat(ScoreBlockParser.stripScoreBlock(null)).isNull();
    }
}
