package com.ruoyi.knows.ai.gateway;

import java.util.List;

/**
 * AI Gateway 文本向量化结果契约（与输入文本列表一一对应，向量已单位化）。
 */
public record AiEmbedResult(
        List<float[]> vectors,
        AiUsage usage,
        String provider,
        String model,
        int attemptNo,
        long latencyMs
) {

    public AiEmbedResult {
        vectors = vectors == null ? List.of() : List.copyOf(vectors);
        usage = usage == null ? AiUsage.empty() : usage;
        provider = provider == null ? "" : provider;
        model = model == null ? "" : model;
        attemptNo = Math.max(1, attemptNo);
        latencyMs = Math.max(0L, latencyMs);
    }

    public float[] firstVector() {
        return vectors.isEmpty() ? null : vectors.get(0);
    }
}
