package com.ruoyi.knows.ai.gateway;

import java.util.List;

/**
 * AI Gateway 文本重排请求契约。
 */
public record AiRerankRequest(
        String query,
        List<String> documents,
        int topN,
        Long userId,
        String sessionId,
        String traceId
) {

    public static final String CAP_RERANK = "rerank";

    public AiRerankRequest {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("重排 query 不能为空");
        }
        if (documents == null || documents.isEmpty()) {
            throw new IllegalArgumentException("重排候选文档不能为空");
        }
        if (topN <= 0) {
            throw new IllegalArgumentException("重排 topN 必须大于 0");
        }
        documents = List.copyOf(documents);
        traceId = traceId == null ? "" : traceId.trim();
    }
}
