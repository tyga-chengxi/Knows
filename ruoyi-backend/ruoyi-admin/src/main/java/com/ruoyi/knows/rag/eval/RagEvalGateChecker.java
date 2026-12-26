package com.ruoyi.knows.rag.eval;

import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.domain.vo.RagEvalResultVo;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * RAG 离线评测发布门禁校验器（纯逻辑，L1 可测）。
 *
 * <p>默认硬门槛：
 * <ul>
 *   <li>{@code Recall@10 >= 0.85}（提供基线报表且基线 > 0 时额外校验相对提升 ≥ 15%）；</li>
 *   <li>{@code leakRate == 0}（越权零泄漏红线）；</li>
 *   <li>{@code p95Ms <= 1500}（检索+重排 P95 延迟上限）。</li>
 * </ul></p>
 */
@Component
public class RagEvalGateChecker {

    public static final BigDecimal DEFAULT_MIN_RECALL_AT_10 = new BigDecimal("0.8500");
    public static final BigDecimal DEFAULT_MAX_LEAK_RATE = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    public static final int DEFAULT_MAX_P95_MS = 1500;
    public static final BigDecimal DEFAULT_MIN_BASELINE_UPLIFT = new BigDecimal("0.1500");

    /** 使用默认门槛校验单份报表（不含基线提升校验） */
    public GateCheckResult check(KnowsRagEvalReport report) {
        return check(report, null, GateThresholds.defaults());
    }

    /** 使用默认门槛校验内存评测结果 VO */
    public GateCheckResult check(RagEvalResultVo vo) {
        if (vo == null) {
            return new GateCheckResult(false, List.of("评测结果为空"));
        }
        return checkValues(vo.getRecallAt10(), vo.getLeakRate(), vo.getP95Ms(), null, GateThresholds.defaults());
    }

    /** 按指定基线与门槛校验评测报表 */
    public GateCheckResult check(KnowsRagEvalReport report,
                                 KnowsRagEvalReport baseline,
                                 GateThresholds thresholds) {
        if (report == null) {
            return new GateCheckResult(false, List.of("评测报表不能为空"));
        }
        GateThresholds effective = thresholds == null ? GateThresholds.defaults() : thresholds;
        BigDecimal baselineRecall10 = baseline == null ? null : baseline.getRecallAt10();
        return checkValues(report.getRecallAt10(), report.getLeakRate(), report.getP95Ms(), baselineRecall10, effective);
    }

    /** 纯指标值门禁校验（便于 L1 边界测试） */
    public static GateCheckResult checkValues(BigDecimal recallAt10,
                                              BigDecimal leakRate,
                                              Integer p95Ms,
                                              BigDecimal baselineRecallAt10,
                                              GateThresholds thresholds) {
        GateThresholds t = thresholds == null ? GateThresholds.defaults() : thresholds;
        List<String> failures = new ArrayList<>();

        if (recallAt10 == null || recallAt10.compareTo(t.minRecallAt10()) < 0) {
            failures.add("Recall@10 未达标: actual=" + recallAt10 + ", required>=" + t.minRecallAt10());
        }
        if (leakRate == null || leakRate.compareTo(t.maxLeakRate()) > 0) {
            failures.add("越权泄漏率超标(必须为 0): actual=" + leakRate + ", allowed<=" + t.maxLeakRate());
        }
        if (p95Ms == null || p95Ms < 0 || p95Ms > t.maxP95Ms()) {
            failures.add("P95 延迟超标: actual=" + p95Ms + "ms, allowed<=" + t.maxP95Ms() + "ms");
        }
        if (baselineRecallAt10 != null
                && baselineRecallAt10.compareTo(BigDecimal.ZERO) > 0
                && recallAt10 != null
                && t.minBaselineUpliftRatio() != null
                && t.minBaselineUpliftRatio().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal uplift = recallAt10.subtract(baselineRecallAt10)
                    .divide(baselineRecallAt10, 4, RoundingMode.HALF_UP);
            if (uplift.compareTo(t.minBaselineUpliftRatio()) < 0) {
                failures.add("Recall@10 较基线相对提升不足: actual=" + uplift
                        + ", required>=" + t.minBaselineUpliftRatio());
            }
        }
        return new GateCheckResult(failures.isEmpty(), List.copyOf(failures));
    }

    /** 门禁阈值配置 */
    public record GateThresholds(
            BigDecimal minRecallAt10,
            BigDecimal maxLeakRate,
            int maxP95Ms,
            BigDecimal minBaselineUpliftRatio
    ) {
        public GateThresholds {
            minRecallAt10 = minRecallAt10 == null ? DEFAULT_MIN_RECALL_AT_10 : minRecallAt10;
            maxLeakRate = maxLeakRate == null ? DEFAULT_MAX_LEAK_RATE : maxLeakRate;
            if (maxP95Ms <= 0) {
                throw new IllegalArgumentException("maxP95Ms 必须大于 0");
            }
        }

        public static GateThresholds defaults() {
            return new GateThresholds(
                    DEFAULT_MIN_RECALL_AT_10,
                    DEFAULT_MAX_LEAK_RATE,
                    DEFAULT_MAX_P95_MS,
                    DEFAULT_MIN_BASELINE_UPLIFT
            );
        }
    }

    /** 门禁校验结论 */
    public record GateCheckResult(boolean passed, List<String> failures) {
        public GateCheckResult {
            failures = failures == null ? List.of() : List.copyOf(failures);
        }
    }
}
