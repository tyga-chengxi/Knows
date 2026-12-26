package com.ruoyi.knows.m2.rag;

import com.ruoyi.knows.rag.ingest.RagChunkSplitter;
import com.ruoyi.knows.rag.ingest.RagChunkSplitter.ChunkPiece;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L1 纯逻辑测试：Markdown 标题层级切块、重叠窗口、超长单段切分、空文本拒绝与 contentHash 稳定性。
 */
class RagChunkSplitterTest {

    @Test
    void split_shouldRespectMarkdownHeadingHierarchy() {
        String md = """
                # MySQL 索引原理
                InnoDB 使用 B+ 树组织主键索引与二级索引。

                ## 最左前缀原则
                联合索引按定义顺序匹配，遇到范围查询后续列无法走索引。

                ### 覆盖索引优化
                查询列全部包含在二级索引中即可避免回表。
                """;
        List<ChunkPiece> chunks = RagChunkSplitter.split("数据库手册", md, 300, 40);
        assertEquals(3, chunks.size());
        assertEquals(0, chunks.get(0).chunkIndex());
        assertTrue(chunks.get(0).title().contains("MySQL 索引原理"));
        assertTrue(chunks.get(1).title().contains("MySQL 索引原理") && chunks.get(1).title().contains("最左前缀原则"));
        assertTrue(chunks.get(2).title().contains("覆盖索引优化"));
    }

    @Test
    void split_shouldKeepOverlapWindowAndSplitOversizedSingleParagraph() {
        StringBuilder longPara = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            longPara.append("第").append(i).append("句讲解分布式锁与Redisson看门狗自动续期机制。");
        }
        List<ChunkPiece> chunks = RagChunkSplitter.split("Redis指南", longPara.toString(), 120, 30);
        assertTrue(chunks.size() >= 3, "超长段落应被切分为多块");
        for (ChunkPiece c : chunks) {
            assertTrue(c.charCount() <= 120, "每块长度不超过 maxChars");
            assertTrue(c.tokenCount() >= 1);
            assertEquals(64, c.contentHash().length());
        }
        // 相邻块尾部与头部存在重叠片段
        String tail0 = chunks.get(0).content().substring(chunks.get(0).content().length() - 15);
        assertTrue(chunks.get(1).content().contains(tail0), "相邻切片应保留重叠上下文");

        // 无标点超长单句按步长硬切
        String solid = "A".repeat(250);
        List<ChunkPiece> hardSplit = RagChunkSplitter.split("长串", solid, 100, 20);
        assertTrue(hardSplit.size() >= 3);
        hardSplit.forEach(p -> assertTrue(p.charCount() <= 100));
    }

    @Test
    void split_shouldRejectBlankTextAndInvalidWindowParameters() {
        assertThrows(IllegalArgumentException.class, () -> RagChunkSplitter.split("t", null));
        assertThrows(IllegalArgumentException.class, () -> RagChunkSplitter.split("t", "   \n\t  "));
        assertThrows(IllegalArgumentException.class, () -> RagChunkSplitter.split("t", "正文", 0, 0));
        assertThrows(IllegalArgumentException.class, () -> RagChunkSplitter.split("t", "正文", 100, -1));
        assertThrows(IllegalArgumentException.class, () -> RagChunkSplitter.split("t", "正文", 100, 100));
    }

    @Test
    void contentHash_shouldBeDeterministicAcrossRuns() {
        List<ChunkPiece> run1 = RagChunkSplitter.split("JVM", "# GC\r\nG1采用分代Region回收。", 200, 20);
        List<ChunkPiece> run2 = RagChunkSplitter.split("JVM", "# GC\nG1采用分代Region回收。", 200, 20);
        assertEquals(run1.size(), run2.size());
        assertEquals(run1.get(0).contentHash(), run2.get(0).contentHash());
        assertEquals(RagChunkSplitter.sha256(run1.get(0).content()), run1.get(0).contentHash());
    }
}
