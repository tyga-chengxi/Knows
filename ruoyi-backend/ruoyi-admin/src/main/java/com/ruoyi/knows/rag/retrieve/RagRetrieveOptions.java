package com.ruoyi.knows.rag.retrieve;

/**
 * 混合检索调用参数（封装候选窗口、TopK、重排开关、真余弦阈值与追踪信息）。
 */
public record RagRetrieveOptions(
        int candidateLimit,
        int topK,
        boolean useRerank,
        double minCosine,
        String sessionId,
        String traceId
) {

    public RagRetrieveOptions {
        sessionId = sessionId == null ? "" : sessionId;
        traceId = traceId == null ? "" : traceId;
    }

    public static RagRetrieveOptions of(int candidateLimit, int topK, boolean useRerank, double minCosine) {
        return new RagRetrieveOptions(candidateLimit, topK, useRerank, minCosine, "", "");
    }
}
