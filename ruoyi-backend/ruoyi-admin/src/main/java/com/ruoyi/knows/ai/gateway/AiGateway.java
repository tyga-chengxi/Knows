package com.ruoyi.knows.ai.gateway;

import reactor.core.publisher.Flux;

/**
 * M2 统一 AI Gateway 端口：收口全部 LLM 流式/同步对话、Embedding 与 Rerank 调用。
 *
 * <p>业务层只依赖本端口，禁止直接注入供应商 SDK 或绕过熔断、并发槽、Token 计量与平台预算护栏。</p>
 */
public interface AiGateway {

    /** 流式对话（首 token 前可按候选链降级重试；首 token 后异常抛 {@link AiMidStreamException} 不混答） */
    Flux<AiStreamChunk> chatStream(AiChatRequest request);

    /** 非流式同步对话（意图分类、复盘总结、简历分析、周报复盘共用） */
    AiChatResult chat(AiChatRequest request);

    /** 文本向量化（支持单条与批量，返回单位化 float[] 向量） */
    AiEmbedResult embed(AiEmbedRequest request);

    /** 文本重排（短超时失败返回 {@link AiRerankResult#degraded()} 降级结果，不阻断主链路） */
    AiRerankResult rerank(AiRerankRequest request);
}
