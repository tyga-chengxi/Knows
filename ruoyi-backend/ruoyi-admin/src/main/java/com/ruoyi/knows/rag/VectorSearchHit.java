package com.ruoyi.knows.rag;

/**
 * 向量或关键词召回候选命中契约（score 在 Dense 路为真实余弦相似度 [-1, 1]）。
 */
public record VectorSearchHit(
        Long chunkId,
        double score,
        String source
) {

    public static final String SOURCE_DENSE = "dense";
    public static final String SOURCE_KEYWORD = "keyword";
    public static final String SOURCE_RRF = "rrf";

    public VectorSearchHit {
        if (chunkId == null || chunkId <= 0) {
            throw new IllegalArgumentException("chunkId 必须为正整数");
        }
        source = source == null ? "" : source;
    }
}
