package com.ruoyi.knows.ai.gateway;

import com.ruoyi.knows.service.rag.DashScopeReranker;
import com.ruoyi.knows.service.rag.VectorCodec;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;

/**
 * DashScope 主供应商适配器：复用既有 Spring AI {@link ChatModel}/{@link EmbeddingModel}
 * 与 {@link DashScopeReranker}，保证本地配置与既有测试替身 {@code TestDoublesConfig} 零破坏。
 */
@Component
public class DashScopeAiProvider implements AiProviderAdapter {

    public static final String PROVIDER = "dashscope";

    private final ObjectProvider<ChatModel> chatModelProvider;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final ObjectProvider<DashScopeReranker> rerankerProvider;

    @Value("${spring.ai.dashscope.chat.options.model:qwen-max}")
    private String chatModelName;

    @Value("${spring.ai.dashscope.embedding.options.model:text-embedding-v3}")
    private String embedModelName;

    @Value("${knows.rag.rerank-model:gte-rerank-v2}")
    private String rerankModelName;

    public DashScopeAiProvider(ObjectProvider<ChatModel> chatModelProvider,
                               ObjectProvider<EmbeddingModel> embeddingModelProvider,
                               ObjectProvider<DashScopeReranker> rerankerProvider) {
        this.chatModelProvider = chatModelProvider;
        this.embeddingModelProvider = embeddingModelProvider;
        this.rerankerProvider = rerankerProvider;
    }

    @Override
    public String providerName() {
        return PROVIDER;
    }

    @Override
    public boolean isAvailable(String capability) {
        if (AiEmbedRequest.CAP_EMBED.equalsIgnoreCase(capability)) {
            return embeddingModelProvider.getIfAvailable() != null;
        }
        if (AiRerankRequest.CAP_RERANK.equalsIgnoreCase(capability)) {
            DashScopeReranker reranker = rerankerProvider.getIfAvailable();
            return reranker != null && reranker.isEnabled();
        }
        return chatModelProvider.getIfAvailable() != null;
    }

    @Override
    public String defaultModel(String capability) {
        if (AiEmbedRequest.CAP_EMBED.equalsIgnoreCase(capability)) {
            return embedModelName == null || embedModelName.isBlank() ? "text-embedding-v3" : embedModelName;
        }
        if (AiRerankRequest.CAP_RERANK.equalsIgnoreCase(capability)) {
            return rerankModelName == null || rerankModelName.isBlank() ? "gte-rerank-v2" : rerankModelName;
        }
        return chatModelName == null || chatModelName.isBlank() ? "qwen-max" : chatModelName;
    }

    @Override
    public Flux<AiStreamChunk> chatStream(AiChatRequest request, String model, int attemptNo) {
        ChatModel chatModel = chatModelProvider.getIfAvailable();
        if (chatModel == null) {
            return Flux.error(new AiGatewayException(
                    AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "DashScope ChatModel 未装配", true, 503));
        }
        String effectiveModel = model == null || model.isBlank() ? defaultModel(request.capability()) : model;
        return Flux.defer(() -> {
            Flux<ChatResponse> upstream = chatModel.stream(request.prompt());
            if (upstream == null) {
                return Flux.error(new AiGatewayException(
                        AiGatewayException.CODE_UPSTREAM_ERROR, "DashScope 流式响应为空", true, 502));
            }
            return upstream.map(response -> {
                String text = extractText(response);
                AiUsage usage = extractUsage(response);
                return new AiStreamChunk(text, usage, PROVIDER, effectiveModel, attemptNo, false);
            });
        });
    }

    @Override
    public AiChatResult chat(AiChatRequest request, String model, int attemptNo) {
        ChatModel chatModel = chatModelProvider.getIfAvailable();
        if (chatModel == null) {
            throw new AiGatewayException(
                    AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "DashScope ChatModel 未装配", true, 503);
        }
        String effectiveModel = model == null || model.isBlank() ? defaultModel(request.capability()) : model;
        long start = System.currentTimeMillis();
        ChatResponse response = chatModel.call(request.prompt());
        long latency = System.currentTimeMillis() - start;
        String text = extractText(response);
        AiUsage usage = extractUsage(response);
        if (usage == null) {
            usage = AiUsage.estimated(TokenEstimator.estimatePrompt(request.prompt()),
                    TokenEstimator.estimateText(text));
        }
        return new AiChatResult(text, usage, PROVIDER, effectiveModel, attemptNo, latency);
    }

    @Override
    public AiEmbedResult embed(AiEmbedRequest request, String model, int attemptNo) {
        EmbeddingModel embeddingModel = embeddingModelProvider.getIfAvailable();
        if (embeddingModel == null) {
            throw new AiGatewayException(
                    AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "DashScope EmbeddingModel 未装配", true, 503);
        }
        String effectiveModel = model == null || model.isBlank() ? defaultModel(AiEmbedRequest.CAP_EMBED) : model;
        long start = System.currentTimeMillis();
        List<String> truncated = new ArrayList<>(request.texts().size());
        for (String text : request.texts()) {
            truncated.add(VectorCodec.truncate(text == null ? "" : text));
        }
        List<float[]> rawVectors = embeddingModel.embed(truncated);
        List<float[]> normalized = new ArrayList<>(rawVectors.size());
        for (float[] vec : rawVectors) {
            normalized.add(VectorCodec.normalize(vec));
        }
        long latency = System.currentTimeMillis() - start;
        AiUsage usage = AiUsage.estimated(TokenEstimator.estimateTexts(truncated), 0);
        return new AiEmbedResult(normalized, usage, PROVIDER, effectiveModel, attemptNo, latency);
    }

    @Override
    public AiRerankResult rerank(AiRerankRequest request, String model) {
        DashScopeReranker reranker = rerankerProvider.getIfAvailable();
        if (reranker == null || !reranker.isEnabled()) {
            return AiRerankResult.degraded(0L, "reranker_disabled");
        }
        long start = System.currentTimeMillis();
        int[] order = reranker.rerank(request.query(), request.documents(), request.topN());
        long latency = System.currentTimeMillis() - start;
        if (order == null || order.length == 0) {
            return AiRerankResult.degraded(latency, "reranker_empty_or_timeout");
        }
        String effectiveModel = model == null || model.isBlank() ? defaultModel(AiRerankRequest.CAP_RERANK) : model;
        return AiRerankResult.success(order, PROVIDER, effectiveModel, latency);
    }

    private static String extractText(ChatResponse response) {
        if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
            return "";
        }
        String text = response.getResult().getOutput().getText();
        return text == null ? "" : text;
    }

    private static AiUsage extractUsage(ChatResponse response) {
        if (response == null || response.getMetadata() == null || response.getMetadata().getUsage() == null) {
            return null;
        }
        Usage u = response.getMetadata().getUsage();
        int prompt = u.getPromptTokens() == null ? 0 : u.getPromptTokens();
        int completion = u.getCompletionTokens() == null ? 0 : u.getCompletionTokens();
        int total = u.getTotalTokens() == null ? prompt + completion : u.getTotalTokens();
        if (prompt == 0 && completion == 0 && total == 0) {
            return null;
        }
        return AiUsage.actual(prompt, completion, total);
    }
}
