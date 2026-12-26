package com.ruoyi.knows.rag;

/**
 * RAG 命中引用契约（随回合事件与聊天记录落库，供复盘与前端展示溯源）。
 */
public record RagCitation(
        Long docId,
        Long chunkId,
        Long legacyKnowledgeId,
        int chunkIndex,
        String title,
        String source,
        double score
) {
}
