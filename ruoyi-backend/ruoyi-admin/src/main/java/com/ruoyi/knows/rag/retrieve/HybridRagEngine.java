package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.ai.gateway.AiRerankRequest;
import com.ruoyi.knows.ai.gateway.AiRerankResult;
import com.ruoyi.knows.rag.RagRetrievalResult;
import com.ruoyi.knows.rag.VectorSearchHit;
import com.ruoyi.knows.observability.KnowsMetrics;
import com.ruoyi.knows.service.rag.DashScopeReranker;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * M2 混合检索引擎：
 * 硬上限守卫（MAX_CANDIDATE_LIMIT=200 / MAX_TOP_K=20，拒绝 <=0 全扫）
 * → Dense（Qdrant 真余弦阈值）+ Fulltext（MySQL 8 ngram）并行召回
 * → RRF(k=60) 融合 → 回 MySQL 二次权限复核（fail-closed）
 * → AiGateway.rerank（800ms 短超时降级标 degraded=true）→ RagContextFormatter（2400/800 字与不可信边界）。
 */
@Component
public class HybridRagEngine {

    private static final Logger log = LoggerFactory.getLogger(HybridRagEngine.class);

    public static final int MAX_CANDIDATE_LIMIT = 200;
    public static final int MAX_TOP_K = 20;
    public static final int DEFAULT_TOP_K = 5;
    public static final int DEFAULT_RERANK_WINDOW = 20;
    public static final long DEFAULT_RERANK_TIMEOUT_MS = 800L;

    private final QdrantDenseRetriever denseRetriever;
    private final FulltextKeywordRetriever fulltextRetriever;
    private final RrfFusionRanker rrfRanker;
    private final KnowledgeVisibilityFilter visibilityFilter;
    private final RagContextFormatter contextFormatter;
    private final ObjectProvider<AiGateway> aiGatewayProvider;
    private final AiGateway directAiGateway;
    private final DashScopeReranker fallbackReranker;
    private final int defaultCandidateLimit;
    private final boolean defaultRerankEnabled;
    private final long rerankTimeoutMs;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    @Autowired
    public HybridRagEngine(QdrantDenseRetriever denseRetriever, FulltextKeywordRetriever fulltextRetriever,
                           RrfFusionRanker rrfRanker, KnowledgeVisibilityFilter visibilityFilter,
                           RagContextFormatter contextFormatter, ObjectProvider<AiGateway> aiGatewayProvider,
                           DashScopeReranker fallbackReranker,
                           @Value("${knows.rag.candidate-limit:200}") int defaultCandidateLimit,
                           @Value("${knows.rag.rerank-enabled:true}") boolean defaultRerankEnabled,
                           @Value("${knows.rag.rerank-timeout-ms:800}") long rerankTimeoutMs) {
        this(denseRetriever, fulltextRetriever, rrfRanker, visibilityFilter, contextFormatter,
                aiGatewayProvider, null, fallbackReranker, defaultCandidateLimit, defaultRerankEnabled, rerankTimeoutMs);
    }

    /** 供纯逻辑单测直接装配的构造函数 */
    public HybridRagEngine(QdrantDenseRetriever denseRetriever, FulltextKeywordRetriever fulltextRetriever,
                           RrfFusionRanker rrfRanker, KnowledgeVisibilityFilter visibilityFilter,
                           RagContextFormatter contextFormatter, AiGateway aiGateway,
                           DashScopeReranker fallbackReranker, int defaultCandidateLimit,
                           boolean defaultRerankEnabled, long rerankTimeoutMs) {
        this(denseRetriever, fulltextRetriever, rrfRanker, visibilityFilter, contextFormatter,
                null, aiGateway, fallbackReranker, defaultCandidateLimit, defaultRerankEnabled, rerankTimeoutMs);
        validateStartupConfig();
    }

    private HybridRagEngine(QdrantDenseRetriever denseRetriever, FulltextKeywordRetriever fulltextRetriever,
                            RrfFusionRanker rrfRanker, KnowledgeVisibilityFilter visibilityFilter,
                            RagContextFormatter contextFormatter, ObjectProvider<AiGateway> aiGatewayProvider,
                            AiGateway directAiGateway, DashScopeReranker fallbackReranker,
                            int defaultCandidateLimit, boolean defaultRerankEnabled, long rerankTimeoutMs) {
        this.denseRetriever = denseRetriever;
        this.fulltextRetriever = fulltextRetriever;
        this.rrfRanker = rrfRanker;
        this.visibilityFilter = visibilityFilter;
        this.contextFormatter = contextFormatter;
        this.aiGatewayProvider = aiGatewayProvider;
        this.directAiGateway = directAiGateway;
        this.fallbackReranker = fallbackReranker;
        this.defaultCandidateLimit = defaultCandidateLimit;
        this.defaultRerankEnabled = defaultRerankEnabled;
        this.rerankTimeoutMs = rerankTimeoutMs > 0 ? rerankTimeoutMs : DEFAULT_RERANK_TIMEOUT_MS;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    @PostConstruct
    void validateStartupConfig() {
        validateBounds(defaultCandidateLimit, DEFAULT_TOP_K);
    }

    public int defaultCandidateLimit() {
        return defaultCandidateLimit;
    }

    public double defaultMinCosine() {
        return denseRetriever.defaultMinCosine();
    }

    public boolean defaultRerankEnabled() {
        return defaultRerankEnabled;
    }

    public int rrfK() {
        return rrfRanker.defaultK();
    }

    /** 硬上限参数校验：拒绝 <=0 全表扫描与超上限请求 */
    public static void validateBounds(int candidateLimit, int topK) {
        if (candidateLimit <= 0 || candidateLimit > MAX_CANDIDATE_LIMIT) {
            throw new IllegalArgumentException(
                    "candidateLimit 须在 1~" + MAX_CANDIDATE_LIMIT + " 之间，禁止 <=0 全表扫描，当前=" + candidateLimit);
        }
        if (topK <= 0 || topK > MAX_TOP_K) {
            throw new IllegalArgumentException("topK 须在 1~" + MAX_TOP_K + " 之间，当前=" + topK);
        }
    }

    /** 使用默认参数执行混合检索 */
    public RagRetrievalResult retrieve(String query, Long userId, Long careerId) {
        return retrieve(query, userId, careerId, RagRetrieveOptions.of(
                defaultCandidateLimit, DEFAULT_TOP_K, defaultRerankEnabled, denseRetriever.defaultMinCosine()));
    }

    /** 按显式选项执行混合检索、二次权限复核、短超时重排与上下文装配 */
    public RagRetrievalResult retrieve(String query, Long userId, Long careerId, RagRetrieveOptions options) {
        if (options == null) {
            throw new IllegalArgumentException("RagRetrieveOptions 不能为空");
        }
        validateBounds(options.candidateLimit(), options.topK());
        if (query == null || query.isBlank()) {
            return RagRetrievalResult.empty();
        }

        long start = System.currentTimeMillis();
        boolean degraded = false;
        String degradeReason = "";

        // 1. Dense + MySQL FULLTEXT 并行召回
        QdrantDenseRetriever.DenseSearchResult denseResult;
        List<VectorSearchHit> keywordHits;
        if (denseRetriever.isAvailable()) {
            CompletableFuture<QdrantDenseRetriever.DenseSearchResult> denseFuture =
                    CompletableFuture.supplyAsync(() -> denseRetriever.searchWithStatus(
                            query, userId, careerId, options.candidateLimit(), options.minCosine(), options.traceId()));
            keywordHits = fulltextRetriever.search(query, userId, careerId, options.candidateLimit());
            denseResult = joinDenseFuture(denseFuture);
        } else {
            denseResult = QdrantDenseRetriever.DenseSearchResult.empty();
            keywordHits = fulltextRetriever.search(query, userId, careerId, options.candidateLimit());
        }
        if (denseResult.degraded()) {
            degraded = true;
            degradeReason = denseResult.degradeReason();
            metrics.recordRagDegraded("dense", degradeReason);
        }

        // 2. RRF(k=60) 融合
        int coarseLimit = Math.min(options.candidateLimit(), Math.max(DEFAULT_RERANK_WINDOW, options.topK() * 2));
        List<VectorSearchHit> fused = rrfRanker.fuse(denseResult.hits(), keywordHits, coarseLimit);
        if (fused.isEmpty()) {
            long elapsed = System.currentTimeMillis() - start;
            metrics.recordRagRetrieve(degraded, elapsed);
            return new RagRetrievalResult(List.of(), List.of(), "",
                    elapsed, 0L, false, degraded, degradeReason, 0);
        }

        List<Long> fusedIds = new ArrayList<>(fused.size());
        Map<Long, Double> scoreByChunkId = new HashMap<>(fused.size());
        for (VectorSearchHit hit : fused) {
            fusedIds.add(hit.chunkId());
            scoreByChunkId.put(hit.chunkId(), hit.score());
        }

        // 3. 回 MySQL 二次权限复核（送重排与拼 Prompt 前完成，防止越权文本外泄）
        KnowledgeVisibilityFilter.VisibilityFilterResult verified =
                visibilityFilter.filterAndHydrate(fusedIds, userId, careerId);
        if (verified.filteredCount() > 0) {
            metrics.recordRagVisibilityFiltered("post_db_recheck", verified.filteredCount());
        }
        long retrieveMs = System.currentTimeMillis() - start;
        if (verified.allowed().isEmpty()) {
            metrics.recordRagRetrieve(degraded, retrieveMs);
            return new RagRetrievalResult(List.of(), List.of(), "",
                    retrieveMs, 0L, false, degraded, degradeReason, verified.filteredCount());
        }

        // 4. 短超时重排（800ms 超时/失败降级保留 RRF 顺序并标 degraded=true）
        List<RagChunkRecord> candidates = verified.allowed();
        List<RagChunkRecord> selected = sliceTop(candidates, options.topK());
        long rerankMs = 0L;
        boolean reranked = false;
        if (options.useRerank() && candidates.size() > 1) {
            List<RagChunkRecord> coarse = candidates.subList(0, Math.min(DEFAULT_RERANK_WINDOW, candidates.size()));
            int targetTopN = Math.min(options.topK(), coarse.size());
            RerankOutcome outcome = runRerankWithTimeout(query, coarse, targetTopN, userId, options);
            rerankMs = outcome.latencyMs();
            if (outcome.degraded()) {
                degraded = true;
                degradeReason = degradeReason.isEmpty() ? outcome.reason() : degradeReason + "," + outcome.reason();
                metrics.recordRagDegraded("rerank", outcome.reason());
            } else if (outcome.reordered() != null && !outcome.reordered().isEmpty()) {
                reranked = true;
                selected = outcome.reordered();
            }
        }

        // 5. 封装 2400/800 字上下文、<<<RAG_CONTEXT>>> 边界与 RagCitation
        RagContextFormatter.FormattedRagContext formatted = contextFormatter.format(selected, scoreByChunkId);
        metrics.recordRagRetrieve(degraded, System.currentTimeMillis() - start);
        return new RagRetrievalResult(formatted.items(), formatted.citations(), formatted.formattedContext(),
                retrieveMs, rerankMs, reranked, degraded, degradeReason, verified.filteredCount());
    }

    private QdrantDenseRetriever.DenseSearchResult joinDenseFuture(
            CompletableFuture<QdrantDenseRetriever.DenseSearchResult> future) {
        try {
            return future.get(3000L, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            future.cancel(true);
            log.warn("[RAG-Dense] 异步召回等待失败，降级纯关键词: {}", e.getMessage());
            return QdrantDenseRetriever.DenseSearchResult.degraded("dense_async_timeout");
        }
    }

    private RerankOutcome runRerankWithTimeout(String query, List<RagChunkRecord> coarse,
                                               int topN, Long userId, RagRetrieveOptions options) {
        AiGateway gateway = resolveAiGateway();
        if (gateway == null && (fallbackReranker == null || !fallbackReranker.isEnabled())) {
            return new RerankOutcome(null, 0L, false, "");
        }
        List<String> docs = coarse.stream().map(r -> r.content() == null ? "" : r.content()).toList();
        AiRerankRequest req = new AiRerankRequest(query, docs, topN, userId, options.sessionId(), options.traceId());
        long start = System.currentTimeMillis();
        CompletableFuture<AiRerankResult> future = CompletableFuture.supplyAsync(() ->
                gateway != null ? gateway.rerank(req) : fallbackReranker.rerankResult(req));
        try {
            AiRerankResult res = future.get(rerankTimeoutMs, TimeUnit.MILLISECONDS);
            long latency = System.currentTimeMillis() - start;
            if (res == null) {
                return new RerankOutcome(null, latency, true, "rerank_empty");
            }
            if (res.degraded()) {
                String reason = res.degradeReason().isEmpty() ? "rerank_degraded" : res.degradeReason();
                return new RerankOutcome(null, Math.max(latency, res.latencyMs()), true, reason);
            }
            List<RagChunkRecord> reordered = reorderByIndices(coarse, res.indices(), topN);
            return reordered.isEmpty()
                    ? new RerankOutcome(null, latency, true, "rerank_invalid_indices")
                    : new RerankOutcome(reordered, Math.max(latency, res.latencyMs()), false, "");
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("[RAG-Rerank] 重排超过 {}ms 超时，降级保留 RRF 顺序", rerankTimeoutMs);
            return new RerankOutcome(null, System.currentTimeMillis() - start, true, "rerank_timeout");
        } catch (Exception e) {
            future.cancel(true);
            log.warn("[RAG-Rerank] 重排异常，降级保留 RRF 顺序: {}", e.getMessage());
            return new RerankOutcome(null, System.currentTimeMillis() - start, true, "rerank_error");
        }
    }

    private List<RagChunkRecord> reorderByIndices(List<RagChunkRecord> coarse, int[] indices, int topN) {
        if (indices == null || indices.length == 0) {
            return List.of();
        }
        Set<Integer> used = new LinkedHashSet<>();
        List<RagChunkRecord> out = new ArrayList<>(Math.min(topN, indices.length));
        for (int idx : indices) {
            if (idx >= 0 && idx < coarse.size() && used.add(idx)) {
                out.add(coarse.get(idx));
                if (out.size() >= topN) {
                    break;
                }
            }
        }
        return out;
    }

    private List<RagChunkRecord> sliceTop(List<RagChunkRecord> list, int topK) {
        return list.size() <= topK ? List.copyOf(list) : List.copyOf(list.subList(0, topK));
    }

    private AiGateway resolveAiGateway() {
        return directAiGateway != null ? directAiGateway
                : (aiGatewayProvider == null ? null : aiGatewayProvider.getIfAvailable());
    }

    private record RerankOutcome(List<RagChunkRecord> reordered, long latencyMs, boolean degraded, String reason) {
    }
}
