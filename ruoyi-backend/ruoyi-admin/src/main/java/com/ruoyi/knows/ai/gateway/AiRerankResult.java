package com.ruoyi.knows.ai.gateway;

/**
 * AI Gateway 文本重排结果契约。
 *
 * <p>重排超时、未配置或异常时返回 {@code degraded=true} 且 {@code indices} 为空数组，
 * 由检索层保持粗排/RRF 顺序并记录降级指标。</p>
 */
public record AiRerankResult(
        int[] indices,
        boolean degraded,
        String provider,
        String model,
        long latencyMs,
        String degradeReason
) {

    public AiRerankResult {
        indices = indices == null ? new int[0] : indices.clone();
        provider = provider == null ? "" : provider;
        model = model == null ? "" : model;
        latencyMs = Math.max(0L, latencyMs);
        degradeReason = degradeReason == null ? "" : degradeReason;
    }

    public static AiRerankResult degraded(long latencyMs, String reason) {
        return new AiRerankResult(new int[0], true, "", "", latencyMs, reason);
    }

    public static AiRerankResult success(int[] indices, String provider, String model, long latencyMs) {
        return new AiRerankResult(indices, false, provider, model, latencyMs, "");
    }
}
