package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.knows.ai.gateway.AiEmbedRequest;
import com.ruoyi.knows.ai.gateway.AiEmbedResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.rag.VectorSearchHit;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.service.rag.VectorCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dense 语义检索器（经 AiGateway.embed + VectorStore 检索，使用真实余弦相似度阈值 [-1, 1]）。
 *
 * <p>彻底移除旧实现错误的 {@code (dot + 1.0) / 2.0} 映射，直接按真实余弦相似度与
 * {@code knows.rag.dense-min-cosine}（默认 0.35）比对，防止弱相关或负相关切片混入候选。</p>
 */
@Component
public class QdrantDenseRetriever {

    private static final Logger log = LoggerFactory.getLogger(QdrantDenseRetriever.class);

    public static final double DEFAULT_MIN_COSINE = 0.35;

    private final ObjectProvider<VectorStore> vectorStoreProvider;
    private final ObjectProvider<AiGateway> aiGatewayProvider;
    private final VectorStore directVectorStore;
    private final AiGateway directAiGateway;

    private final boolean qdrantEnabled;
    private final String collectionAlias;
    private final double defaultMinCosine;

    @Autowired
    public QdrantDenseRetriever(ObjectProvider<VectorStore> vectorStoreProvider,
                                ObjectProvider<AiGateway> aiGatewayProvider,
                                @Value("${knows.rag.qdrant.enabled:false}") boolean qdrantEnabled,
                                @Value("${knows.rag.qdrant.alias:knows_chunks_active}") String collectionAlias,
                                @Value("${knows.rag.dense-min-cosine:0.35}") double defaultMinCosine) {
        this.vectorStoreProvider = vectorStoreProvider;
        this.aiGatewayProvider = aiGatewayProvider;
        this.directVectorStore = null;
        this.directAiGateway = null;
        this.qdrantEnabled = qdrantEnabled;
        this.collectionAlias = collectionAlias;
        this.defaultMinCosine = validateMinCosine(defaultMinCosine);
    }

    /** 供 L1 纯逻辑单测直接装配的构造函数 */
    public QdrantDenseRetriever(VectorStore vectorStore,
                                AiGateway aiGateway,
                                boolean qdrantEnabled,
                                String collectionAlias,
                                double defaultMinCosine) {
        this.vectorStoreProvider = null;
        this.aiGatewayProvider = null;
        this.directVectorStore = vectorStore;
        this.directAiGateway = aiGateway;
        this.qdrantEnabled = qdrantEnabled;
        this.collectionAlias = collectionAlias;
        this.defaultMinCosine = validateMinCosine(defaultMinCosine);
    }

    /** 当前是否具备 Dense 检索条件（配置开启 + VectorStore 可用 + AiGateway 就绪） */
    public boolean isAvailable() {
        VectorStore store = resolveVectorStore();
        AiGateway gateway = resolveAiGateway();
        return qdrantEnabled && store != null && store.isEnabled() && gateway != null;
    }

    public double defaultMinCosine() {
        return defaultMinCosine;
    }

    public String collectionAlias() {
        return collectionAlias;
    }

    /** 使用默认真余弦阈值检索 */
    public List<VectorSearchHit> search(String query, Long userId, Long careerId, int limit) {
        return searchWithStatus(query, userId, careerId, limit, defaultMinCosine, "").hits();
    }

    /** 指定真余弦阈值检索 */
    public List<VectorSearchHit> search(String query, Long userId, Long careerId, int limit, double minCosine) {
        return searchWithStatus(query, userId, careerId, limit, minCosine, "").hits();
    }

    /** 执行 Dense 检索并返回是否发生降级（Embedding 或 Qdrant 故障时安全降级为空，不阻断关键词路） */
    public DenseSearchResult searchWithStatus(String query, Long userId, Long careerId,
                                              int limit, double minCosine, String traceId) {
        if (limit <= 0 || limit > HybridRagEngine.MAX_CANDIDATE_LIMIT) {
            throw new IllegalArgumentException("Dense 检索 limit 须在 1~" + HybridRagEngine.MAX_CANDIDATE_LIMIT + " 之间");
        }
        double threshold = validateMinCosine(minCosine);
        if (query == null || query.isBlank() || !isAvailable()) {
            return DenseSearchResult.empty();
        }
        AiGateway gateway = resolveAiGateway();
        VectorStore store = resolveVectorStore();

        float[] queryVec;
        try {
            AiEmbedRequest req = AiEmbedRequest.single(VectorCodec.truncate(query), userId, traceId);
            AiEmbedResult embedResult = gateway.embed(req);
            queryVec = embedResult == null ? null : embedResult.firstVector();
            if (queryVec == null || queryVec.length == 0) {
                log.warn("[RAG-Dense] 向量化返回空向量，降级纯关键词");
                return DenseSearchResult.degraded("embed_empty");
            }
            queryVec = VectorCodec.normalize(queryVec);
        } catch (Exception e) {
            log.warn("[RAG-Dense] 查询向量化失败，降级纯关键词: {}", e.getMessage());
            return DenseSearchResult.degraded("embed_failed");
        }

        try {
            List<VectorSearchHit> rawHits = store.searchDense(
                    collectionAlias, queryVec, userId, careerId, limit, threshold);
            List<VectorSearchHit> filtered = filterByMinCosine(rawHits, threshold, limit);
            return new DenseSearchResult(filtered, false, "");
        } catch (Exception e) {
            log.warn("[RAG-Dense] 向量检索失败，降级纯关键词: {}", e.getMessage());
            return DenseSearchResult.degraded("vector_store_failed");
        }
    }

    /**
     * 纯逻辑真余弦阈值过滤与去重（[-1, 1]，不做 (dot+1)/2 映射）：
     * 过滤 NaN / < minCosine 的弱相关项，按真实余弦降序截断至 limit。
     */
    public static List<VectorSearchHit> filterByMinCosine(List<VectorSearchHit> hits, double minCosine, int limit) {
        double threshold = validateMinCosine(minCosine);
        if (hits == null || hits.isEmpty() || limit <= 0) {
            return List.of();
        }
        Map<Long, VectorSearchHit> bestById = new LinkedHashMap<>();
        for (VectorSearchHit hit : hits) {
            if (hit == null || Double.isNaN(hit.score()) || Double.isInfinite(hit.score())) {
                continue;
            }
            if (hit.score() < threshold) {
                continue;
            }
            VectorSearchHit normalized = new VectorSearchHit(hit.chunkId(), hit.score(), VectorSearchHit.SOURCE_DENSE);
            bestById.merge(hit.chunkId(), normalized,
                    (existing, candidate) -> candidate.score() > existing.score() ? candidate : existing);
        }
        List<VectorSearchHit> sorted = new ArrayList<>(bestById.values());
        sorted.sort(Comparator.comparingDouble(VectorSearchHit::score).reversed()
                .thenComparingLong(VectorSearchHit::chunkId));
        return sorted.size() > limit ? List.copyOf(sorted.subList(0, limit)) : List.copyOf(sorted);
    }

    private static double validateMinCosine(double minCosine) {
        if (Double.isNaN(minCosine) || Double.isInfinite(minCosine) || minCosine < -1.0 || minCosine > 1.0) {
            throw new IllegalArgumentException("dense-min-cosine 必须在 [-1.0, 1.0] 范围内，当前=" + minCosine);
        }
        return minCosine;
    }

    private VectorStore resolveVectorStore() {
        return directVectorStore != null ? directVectorStore
                : (vectorStoreProvider == null ? null : vectorStoreProvider.getIfAvailable());
    }

    private AiGateway resolveAiGateway() {
        return directAiGateway != null ? directAiGateway
                : (aiGatewayProvider == null ? null : aiGatewayProvider.getIfAvailable());
    }

    /** Dense 路结果与降级状态 */
    public record DenseSearchResult(List<VectorSearchHit> hits, boolean degraded, String degradeReason) {
        public static DenseSearchResult empty() {
            return new DenseSearchResult(List.of(), false, "");
        }

        public static DenseSearchResult degraded(String reason) {
            return new DenseSearchResult(List.of(), true, reason == null ? "dense_failed" : reason);
        }
    }
}
