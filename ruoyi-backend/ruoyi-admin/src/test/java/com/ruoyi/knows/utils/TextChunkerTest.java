package com.ruoyi.knows.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：TextChunker（段落优先切分、句子二次切分、超长硬切与相邻重叠）
 */
class TextChunkerTest {

    @Test
    void blankOrNullReturnsEmptyList() {
        assertThat(TextChunker.chunk(null)).isEmpty();
        assertThat(TextChunker.chunk("")).isEmpty();
        assertThat(TextChunker.chunk("   \n\n  ")).isEmpty();
    }

    @Test
    void singleShortParagraphReturnsOneChunkWithoutOverlap() {
        List<String> chunks = TextChunker.chunk("MySQL 索引底层采用 B+ 树。");
        assertThat(chunks).containsExactly("MySQL 索引底层采用 B+ 树。");
    }

    @Test
    void multipleParagraphsAppend20CharOverlapToSubsequentChunks() {
        String para1 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        String para2 = "第二段内容说明事务隔离级别。";

        List<String> chunks = TextChunker.chunk(para1 + "\n\n" + para2);
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0)).isEqualTo(para1);
        String expectedOverlap = para1.substring(para1.length() - 20);
        assertThat(chunks.get(1)).isEqualTo(expectedOverlap + para2);
    }

    @Test
    void oversizedParagraphSplitsBySentencePunctuation() {
        String sentence = "这是用于测试句子切分边界的一句话内容。";
        String longPara = sentence.repeat(100); // > 1500 chars

        List<String> chunks = TextChunker.chunk(longPara);
        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks.get(0).length()).isLessThanOrEqualTo(1500);
        // 后续 chunk 含最多 20 字重叠，因此不超过 1520
        for (int i = 1; i < chunks.size(); i++) {
            assertThat(chunks.get(i).length()).isLessThanOrEqualTo(1520);
        }
    }

    @Test
    void singleOversizedSentenceWithoutPunctuationFallsBackToForceChunk() {
        String noPunctuation = "x".repeat(3100);

        List<String> chunks = TextChunker.chunk(noPunctuation);
        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0)).hasSize(1500);
        assertThat(chunks.get(1)).hasSize(1500 + 20);
        assertThat(chunks.get(2)).hasSize(100 + 20);
    }
}
