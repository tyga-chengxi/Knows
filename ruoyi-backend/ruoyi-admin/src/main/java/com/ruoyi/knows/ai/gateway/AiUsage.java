package com.ruoyi.knows.ai.gateway;

/**
 * AI 单次物理调用的 Token 用量契约。
 *
 * <p>优先采用供应商实报 usage（{@code estimated=false}）；流式未返回时由估算器回落
 * （{@code estimated=true}），并在终态收到 usage 后覆盖修正。</p>
 */
public record AiUsage(
        int promptTokens,
        int completionTokens,
        int totalTokens,
        boolean estimated
) {

    public AiUsage {
        promptTokens = Math.max(0, promptTokens);
        completionTokens = Math.max(0, completionTokens);
        totalTokens = Math.max(totalTokens, promptTokens + completionTokens);
    }

    public static AiUsage empty() {
        return new AiUsage(0, 0, 0, false);
    }

    public static AiUsage actual(int promptTokens, int completionTokens, int totalTokens) {
        return new AiUsage(promptTokens, completionTokens, totalTokens, false);
    }

    public static AiUsage estimated(int promptTokens, int completionTokens) {
        return new AiUsage(promptTokens, completionTokens, promptTokens + completionTokens, true);
    }
}
