package com.ruoyi.knows.rag.retrieve;

import com.ruoyi.knows.rag.VectorSearchHit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * RRF（Reciprocal Rank Fusion）多路召回融合排序器（纯逻辑，L1 可测）。
 *
 * <p>公式：{@code score(d) = sum_i 1.0 / (k + rank_i(d))}（默认 {@code k = 60}，{@code rank_i} 从 1 开始）。
 * 相比线性加权，RRF 对 Dense 余弦分与 FULLTEXT BM25/TF 分的量纲差异天然免疫。</p>
 */
@Component
public class RrfFusionRanker {

    public static final int DEFAULT_K = 60;

    private final int defaultK;

    public RrfFusionRanker(@Value("${knows.rag.rrf-k:60}") int defaultK) {
        if (defaultK <= 0) {
            throw new IllegalArgumentException("knows.rag.rrf-k 必须大于 0，当前=" + defaultK);
        }
        this.defaultK = defaultK;
    }

    public int defaultK() {
        return defaultK;
    }

    /** 使用配置默认 k 融合 Dense 与 Keyword 两路命中 */
    public List<VectorSearchHit> fuse(List<VectorSearchHit> denseHits, List<VectorSearchHit> keywordHits, int topN) {
        return fuse(denseHits, keywordHits, defaultK, topN);
    }

    /** 纯逻辑静态融合入口（指定 k 与 topN，便于 L1 精确断言） */
    public static List<VectorSearchHit> fuse(List<VectorSearchHit> denseHits,
                                             List<VectorSearchHit> keywordHits,
                                             int k, int topN) {
        if (k <= 0) {
            throw new IllegalArgumentException("RRF 常数 k 必须大于 0");
        }
        if (topN <= 0) {
            throw new IllegalArgumentException("RRF topN 必须大于 0");
        }
        Map<Long, FusedAccumulator> accMap = new HashMap<>();
        accumulate(accMap, denseHits, k);
        accumulate(accMap, keywordHits, k);
        if (accMap.isEmpty()) {
            return List.of();
        }
        List<FusedAccumulator> ranked = new ArrayList<>(accMap.values());
        ranked.sort(Comparator.comparingDouble(FusedAccumulator::score).reversed()
                .thenComparingInt(FusedAccumulator::bestRank)
                .thenComparingLong(FusedAccumulator::chunkId));

        int limit = Math.min(topN, ranked.size());
        List<VectorSearchHit> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            FusedAccumulator item = ranked.get(i);
            result.add(new VectorSearchHit(item.chunkId, item.score, VectorSearchHit.SOURCE_RRF));
        }
        return List.copyOf(result);
    }

    private static void accumulate(Map<Long, FusedAccumulator> accMap, List<VectorSearchHit> hits, int k) {
        if (hits == null || hits.isEmpty()) {
            return;
        }
        Set<Long> seenInList = new HashSet<>();
        int rank = 0;
        for (VectorSearchHit hit : hits) {
            if (hit == null || !seenInList.add(hit.chunkId())) {
                continue;
            }
            rank++;
            double contribution = 1.0 / (k + rank);
            final int currentRank = rank;
            accMap.compute(hit.chunkId(), (id, acc) -> {
                if (acc == null) {
                    return new FusedAccumulator(id, contribution, currentRank);
                }
                acc.add(contribution, currentRank);
                return acc;
            });
        }
    }

    private static final class FusedAccumulator {
        private final long chunkId;
        private double score;
        private int bestRank;

        private FusedAccumulator(long chunkId, double score, int bestRank) {
            this.chunkId = chunkId;
            this.score = score;
            this.bestRank = bestRank;
        }

        private void add(double delta, int rank) {
            this.score += delta;
            if (rank < this.bestRank) {
                this.bestRank = rank;
            }
        }

        private long chunkId() {
            return chunkId;
        }

        private double score() {
            return score;
        }

        private int bestRank() {
            return bestRank;
        }
    }
}
