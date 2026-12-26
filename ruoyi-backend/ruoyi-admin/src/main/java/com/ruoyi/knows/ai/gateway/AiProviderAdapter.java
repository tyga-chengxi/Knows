package com.ruoyi.knows.ai.gateway;

import reactor.core.publisher.Flux;

/**
 * M2 AI 供应商适配端口（DashScope 主适配、OpenAI 兼容备用适配共同实现）。
 */
public interface AiProviderAdapter {

    /** 供应商唯一标识（如 dashscope / openai-compat） */
    String providerName();

    /** 是否已配置凭据并可供该能力调用 */
    boolean isAvailable(String capability);

    /** 指定能力对应的默认模型名 */
    String defaultModel(String capability);

    /** 流式对话 */
    Flux<AiStreamChunk> chatStream(AiChatRequest request, String model, int attemptNo);

    /** 非流式同步对话 */
    AiChatResult chat(AiChatRequest request, String model, int attemptNo);

    /** 文本向量化（不支持时抛不支持异常） */
    default AiEmbedResult embed(AiEmbedRequest request, String model, int attemptNo) {
        throw new AiGatewayException(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE,
                "供应商 " + providerName() + " 不支持向量化能力", true, 503);
    }

    /** 文本重排（不支持时返回降级结果） */
    default AiRerankResult rerank(AiRerankRequest request, String model) {
        return AiRerankResult.degraded(0L, "provider_rerank_unsupported");
    }
}
