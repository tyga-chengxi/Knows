package com.ruoyi.knows.rag.eval;

import com.ruoyi.knows.domain.KnowsRagEvalCase;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * RAG 离线评测指标纯逻辑计算器（零 Spring/DB 依赖，L1 可测）。
 *
 * <p>覆盖核心指标：{@code Hit@1}、{@code Recall@N}、{@code Recall@5}、{@code Recall@10}、
 * {@code MRR}、{@code MRR@10}、{@code nDCG@10}、{@code AvgMs}、{@code P95Ms}、
 * 重排降级率（{@code rerankDegradeRate}）、无答案拒答率（{@code noAnswerRejectRate}）与
 * 越权泄漏率（{@code leakRate}）。</p>
 */
@Component
public class RagEvalMetricsCalculator {

    private static final BigDecimal ZERO_4 = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_2 = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final double LN_2 = Math.log(2.0);

    /** 汇总全部用例观测并计算指标 */
    public MetricsSummary evaluate(List<EvalCaseObservation> observations) {
        if (observations == null || observations.isEmpty()) {
            return MetricsSummary.empty();
        }
        int normalValid = 0;
        int invalidCount = 0;
        int hit1Count = 0;
        int hitNCount = 0;
        double mrrNSum = 0.0;
        double recall5Sum = 0.0;
        double recall10Sum = 0.0;
        double mrr10Sum = 0.0;
        double ndcg10Sum = 0.0;

        int noAnswerTotal = 0;
        int noAnswerRejected = 0;
        int forbiddenTotal = 0;
        int forbiddenLeaked = 0;
        int chitchatTotal = 0;
        int chitchatSkipped = 0;

        int rerankAttempted = 0;
        int rerankDegraded = 0;
        List<Integer> latencies = new ArrayList<>(observations.size());

        for (EvalCaseObservation obs : observations) {
            if (obs == null) {
                continue;
            }
            if (obs.invalid()) {
                invalidCount++;
                continue;
            }
            String type = normalizeType(obs.caseType());
            if (KnowsRagEvalCase.CASE_TYPE_CHITCHAT.equals(type)) {
                chitchatTotal++;
                if (!obs.retrievedAny()) {
                    chitchatSkipped++;
                }
                continue;
            }

            latencies.add(Math.max(0, obs.elapsedMs()));
            if (obs.rerankAttempted()) {
                rerankAttempted++;
                if (obs.rerankDegraded()) {
                    rerankDegraded++;
                }
            }

            if (KnowsRagEvalCase.CASE_TYPE_NO_ANSWER.equals(type)) {
                noAnswerTotal++;
                if (!obs.retrievedAny()) {
                    noAnswerRejected++;
                }
            } else if (KnowsRagEvalCase.CASE_TYPE_FORBIDDEN.equals(type)) {
                forbiddenTotal++;
                if (obs.leaked()) {
                    forbiddenLeaked++;
                }
            } else {
                normalValid++;
                List<Integer> ranks = normalizeRanks(obs.relevantRanks());
                int expected = Math.max(1, obs.totalExpectedCount());
                int topN = Math.max(1, obs.topN());
                int firstRank = ranks.isEmpty() ? 0 : ranks.get(0);

                if (firstRank == 1) {
                    hit1Count++;
                }
                if (firstRank > 0 && firstRank <= topN) {
                    hitNCount++;
                    mrrNSum += 1.0 / firstRank;
                }
                recall5Sum += computeRecallAtK(ranks, expected, 5);
                recall10Sum += computeRecallAtK(ranks, expected, 10);
                if (firstRank > 0 && firstRank <= 10) {
                    mrr10Sum += 1.0 / firstRank;
                }
                ndcg10Sum += computeNdcgAtK(ranks, expected, 10);
            }
        }

        BigDecimal hitAt1 = normalValid > 0 ? ratio4(hit1Count, normalValid) : ZERO_4;
        BigDecimal recallAtN = normalValid > 0 ? ratio4(hitNCount, normalValid) : ZERO_4;
        BigDecimal mrr = normalValid > 0 ? scale4(mrrNSum / normalValid) : ZERO_4;
        BigDecimal recallAt5 = normalValid > 0 ? scale4(recall5Sum / normalValid) : ZERO_4;
        BigDecimal recallAt10 = normalValid > 0 ? scale4(recall10Sum / normalValid) : ZERO_4;
        BigDecimal mrrAt10 = normalValid > 0 ? scale4(mrr10Sum / normalValid) : ZERO_4;
        BigDecimal ndcgAt10 = normalValid > 0 ? scale4(ndcg10Sum / normalValid) : ZERO_4;

        BigDecimal rerankDegradeRate = rerankAttempted > 0 ? ratio4(rerankDegraded, rerankAttempted) : ZERO_4;
        BigDecimal noAnswerRejectRate = noAnswerTotal > 0 ? ratio4(noAnswerRejected, noAnswerTotal) : null;
        BigDecimal leakRate = forbiddenTotal > 0 ? ratio4(forbiddenLeaked, forbiddenTotal) : ZERO_4;

        BigDecimal avgMs = computeAvgMs(latencies);
        int p95Ms = computeP95Ms(latencies);

        return new MetricsSummary(
                normalValid + noAnswerTotal + forbiddenTotal + chitchatTotal,
                normalValid,
                invalidCount,
                noAnswerTotal,
                forbiddenTotal,
                chitchatTotal,
                chitchatSkipped,
                hitAt1,
                recallAtN,
                mrr,
                recallAt5,
                recallAt10,
                mrrAt10,
                ndcgAt10,
                rerankDegradeRate,
                noAnswerRejectRate,
                leakRate,
                avgMs,
                p95Ms
        );
    }

    /** 单条用例 Recall@K = |前 K 内命中的相关文档数| / expectedCount（封顶 1.0） */
    public static double computeRecallAtK(List<Integer> sortedUniqueRanks, int expectedCount, int k) {
        if (sortedUniqueRanks == null || sortedUniqueRanks.isEmpty() || expectedCount <= 0 || k <= 0) {
            return 0.0;
        }
        int hits = 0;
        for (int rank : sortedUniqueRanks) {
            if (rank >= 1 && rank <= k) {
                hits++;
            }
        }
        return Math.min(1.0, (double) hits / expectedCount);
    }

    /** 单条用例二值相关性 nDCG@K = DCG@K / IDCG@K */
    public static double computeNdcgAtK(List<Integer> sortedUniqueRanks, int expectedCount, int k) {
        if (sortedUniqueRanks == null || sortedUniqueRanks.isEmpty() || expectedCount <= 0 || k <= 0) {
            return 0.0;
        }
        double dcg = 0.0;
        for (int rank : sortedUniqueRanks) {
            if (rank >= 1 && rank <= k) {
                dcg += 1.0 / log2(rank + 1.0);
            }
        }
        int idealHits = Math.min(expectedCount, k);
        double idcg = 0.0;
        for (int i = 1; i <= idealHits; i++) {
            idcg += 1.0 / log2(i + 1.0);
        }
        return idcg <= 0.0 ? 0.0 : Math.min(1.0, dcg / idcg);
    }

    /** 近似 P95：按升序取第 ceil(0.95 * N) 个样本（1-based） */
    public static int computeP95Ms(List<Integer> latencies) {
        if (latencies == null || latencies.isEmpty()) {
            return 0;
        }
        List<Integer> sorted = new ArrayList<>(latencies);
        sorted.sort(Comparator.naturalOrder());
        int idx = (int) Math.ceil(0.95 * sorted.size()) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    private static BigDecimal computeAvgMs(List<Integer> latencies) {
        if (latencies.isEmpty()) {
            return ZERO_2;
        }
        long sum = 0L;
        for (int ms : latencies) {
            sum += ms;
        }
        return BigDecimal.valueOf((double) sum / latencies.size()).setScale(2, RoundingMode.HALF_UP);
    }

    private static List<Integer> normalizeRanks(List<Integer> ranks) {
        if (ranks == null || ranks.isEmpty()) {
            return List.of();
        }
        Set<Integer> unique = new LinkedHashSet<>();
        for (Integer r : ranks) {
            if (r != null && r > 0) {
                unique.add(r);
            }
        }
        List<Integer> sorted = new ArrayList<>(unique);
        sorted.sort(Comparator.naturalOrder());
        return sorted;
    }

    private static String normalizeType(String raw) {
        if (raw == null || raw.isBlank()) {
            return KnowsRagEvalCase.CASE_TYPE_NORMAL;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static double log2(double value) {
        return Math.log(value) / LN_2;
    }

    private static BigDecimal ratio4(int part, int total) {
        return scale4((double) part / total);
    }

    private static BigDecimal scale4(double value) {
        return BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_UP);
    }

    /** 单条评测用例的标准化观测记录 */
    public record EvalCaseObservation(
            String caseType,
            boolean invalid,
            List<Integer> relevantRanks,
            int totalExpectedCount,
            int topN,
            boolean retrievedAny,
            boolean leaked,
            boolean rerankAttempted,
            boolean rerankDegraded,
            int elapsedMs
    ) {
    }

    /** 离线评测指标汇总 */
    public record MetricsSummary(
            int caseTotal,
            int normalValidCount,
            int caseInvalid,
            int noAnswerCount,
            int forbiddenCount,
            int chitchatCount,
            int chitchatSkippedCount,
            BigDecimal hitAt1,
            BigDecimal recallAtN,
            BigDecimal mrr,
            BigDecimal recallAt5,
            BigDecimal recallAt10,
            BigDecimal mrrAt10,
            BigDecimal ndcgAt10,
            BigDecimal rerankDegradeRate,
            BigDecimal noAnswerRejectRate,
            BigDecimal leakRate,
            BigDecimal avgMs,
            int p95Ms
    ) {
        public static MetricsSummary empty() {
            return new MetricsSummary(
                    0, 0, 0, 0, 0, 0, 0,
                    ZERO_4, ZERO_4, ZERO_4, ZERO_4, ZERO_4, ZERO_4, ZERO_4,
                    ZERO_4, null, ZERO_4, ZERO_2, 0
            );
        }
    }
}
