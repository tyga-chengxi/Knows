package com.ruoyi.knows.ai.gateway;

import java.util.List;

/**
 * AI Gateway 文本向量化请求契约（支持单条与批量）。
 */
public record AiEmbedRequest(
        List<String> texts,
        Long userId,
        Long taskId,
        String traceId,
        String preferredModel
) {

    public static final String CAP_EMBED = "embed";

    public AiEmbedRequest {
        if (texts == null || texts.isEmpty()) {
            throw new IllegalArgumentException("向量化输入文本列表不能为空");
        }
        texts = List.copyOf(texts);
        traceId = traceId == null ? "" : traceId.trim();
    }

    public static AiEmbedRequest single(String text, Long userId, String traceId) {
        return new AiEmbedRequest(List.of(text == null ? "" : text), userId, null, traceId, null);
    }

    public static AiEmbedRequest batch(List<String> texts, Long userId, Long taskId, String traceId) {
        return new AiEmbedRequest(texts, userId, taskId, traceId, null);
    }
}
