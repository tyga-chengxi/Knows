package com.ruoyi.knows.ai.gateway;

/**
 * AI Gateway 流式增量片段契约。
 *
 * <p>文本增量可为空（如末包仅携带 usage）；{@code usage} 通常出现在末包，未返回时由网关回落估算。</p>
 */
public record AiStreamChunk(
        String text,
        AiUsage usage,
        String provider,
        String model,
        int attemptNo,
        boolean done
) {

    public static AiStreamChunk delta(String text, String provider, String model, int attemptNo) {
        return new AiStreamChunk(text == null ? "" : text, null, provider, model, attemptNo, false);
    }

    public static AiStreamChunk terminal(AiUsage usage, String provider, String model, int attemptNo) {
        return new AiStreamChunk("", usage, provider, model, attemptNo, true);
    }
}
