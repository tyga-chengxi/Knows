package com.ruoyi.knows.common.sse;

import com.ruoyi.knows.utils.ScoreBlockParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：流式正文过滤器（分隔符跨 chunk、假前缀尾保留、命中后不再吐字、finish 冲刷）。
 */
class StreamDeltaFilterTest {

    @Test
    void separatorAcrossChunksIsSuppressedAndMatchesStrip() {
        StreamDeltaFilter filter = new StreamDeltaFilter();
        List<String> chunks = List.of("前半段正文", "【评", "分与建议】\n评分：8.0/10\n", "建议：补充锁升级细节");
        StringBuilder emitted = new StringBuilder();
        StringBuilder full = new StringBuilder();
        for (String chunk : chunks) {
            full.append(chunk);
            emitted.append(filter.feed(chunk));
        }
        emitted.append(filter.finish());

        assertThat(emitted.toString()).isEqualTo("前半段正文");
        assertThat(emitted.toString()).isEqualTo(ScoreBlockParser.stripScoreBlock(full.toString()));
    }

    @Test
    void falsePrefixAtTailIsRetainedUntilNextChunkOrFinish() {
        StreamDeltaFilter filter = new StreamDeltaFilter();
        assertThat(filter.feed("前缀【评分")).isEqualTo("前缀");
        // 下一块不是分隔符续接，残留的假前缀应原样吐出
        assertThat(filter.feed("与无关正文")).isEqualTo("【评分与无关正文");
        // 后续命中分隔符时只吐命中的之前正文，命中后不再吐字
        assertThat(filter.feed("尾【评分与建议")).isEqualTo("尾");
        assertThat(filter.feed("】后")).isEmpty();
        assertThat(filter.finish()).isEmpty();
    }

    @Test
    void finishFlushesTrailingFakePrefixWhenNoSeparatorHit() {
        StreamDeltaFilter filter = new StreamDeltaFilter();
        assertThat(filter.feed("正文尾部【评分")).isEqualTo("正文尾部");
        assertThat(filter.finish()).isEqualTo("【评分");
        assertThat(filter.finish()).isEmpty();
    }

    @Test
    void separatorAtChunkBoundaryAndAfterHitSuppressesEverything() {
        StreamDeltaFilter filter = new StreamDeltaFilter();
        assertThat(filter.feed("A【评分与建议】")).isEqualTo("A");
        assertThat(filter.feed("评分：9/10\n建议：继续")).isEmpty();
        assertThat(filter.finish()).isEmpty();

        StreamDeltaFilter split = new StreamDeltaFilter();
        assertThat(split.feed("BC" + ScoreBlockParser.SEPARATOR)).isEqualTo("BC");
        assertThat(split.feed("anything")).isEmpty();
        assertThat(split.finish()).isEmpty();
    }

    @Test
    void feedHandlesNullAndEmptyChunks() {
        StreamDeltaFilter filter = new StreamDeltaFilter();
        assertThat(filter.feed(null)).isEmpty();
        assertThat(filter.feed("")).isEmpty();
        assertThat(filter.feed("正常内容")).isEqualTo("正常内容");
        assertThat(filter.finish()).isEmpty();
    }

    @Test
    void outputConcatenationEqualsStripForMultipleSplitPoints() {
        String answer = "第一段【普通文本】结尾\n" + ScoreBlockParser.SEPARATOR + "\n评分：6.5/10\n建议：多练";
        int[] cuts = {0, 2, 5, 11, 12, answer.length() - 3, answer.length()};
        StreamDeltaFilter filter = new StreamDeltaFilter();
        StringBuilder emitted = new StringBuilder();
        int prev = 0;
        for (int cut : cuts) {
            if (cut > prev) {
                emitted.append(filter.feed(answer.substring(prev, cut)));
            }
            prev = Math.max(prev, cut);
        }
        if (prev < answer.length()) {
            emitted.append(filter.feed(answer.substring(prev)));
        }
        emitted.append(filter.finish());

        assertThat(emitted.toString()).isEqualTo(ScoreBlockParser.stripScoreBlock(answer));
    }
}
