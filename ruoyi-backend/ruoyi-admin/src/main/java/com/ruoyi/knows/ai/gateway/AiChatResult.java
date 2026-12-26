package com.ruoyi.knows.ai.gateway;

/**
 * AI Gateway 同步对话结果契约。
 */
public record AiChatResult(
        String content,
        AiUsage usage,
        String provider,
        String model,
        int attemptNo,
        long latencyMs
) {

    public AiChatResult {
        usage = usage == null ? AiUsage.empty() : usage;
        provider = provider == null ? "" : provider;
        model = model == null ? "" : model;
        attemptNo = Math.max(1, attemptNo);
        latencyMs = Math.max(0L, latencyMs);
    }
}
