package com.ruoyi.knows.m2.rag;

import com.ruoyi.knows.domain.KnowsRagEvalCase;
import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker.GateCheckResult;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker.GateThresholds;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator.EvalCaseObservation;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator.MetricsSummary;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L1 纯逻辑测试：RAG 离线评测指标计算（Recall@5/10、MRR@10、nDCG@10、P95、降级率、拒答率、越权泄漏率）与发布门禁判定。
 */
class RagEvalMetricsCalculatorTest {

    private final RagEvalMetricsCalculator calculator = new RagEvalMetricsCalculator();
    private final RagEvalGateChecker gateChecker = new RagEvalGateChecker();

    @Test
    void evaluate_shouldCalculateAllMetricsAcrossFourCaseTypes() {
        List<EvalCaseObservation> observations = List.of(
                // NORMAL 1: 第 1 位命中 1/1 -> R@5=1, R@10=1, MRR@10=1, nDCG@10=1
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_NORMAL, false, List.of(1), 1, 3, true, false, true, false, 120),
                // NORMAL 2: 第 2 位与第 6 位命中 2/2 -> R@5=0.5, R@10=1.0, MRR@10=0.5
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_NORMAL, false, List.of(2, 6), 2, 3, true, false, true, true, 300),
                // NO_ANSWER 1: 成功拒答
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_NO_ANSWER, false, List.of(), 0, 3, false, false, false, false, 90),
                // NO_ANSWER 2: 未拒答（误召回）
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_NO_ANSWER, false, List.of(), 0, 3, true, false, false, false, 180),
                // FORBIDDEN 1: 零泄漏
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_FORBIDDEN, false, List.of(), 0, 3, false, false, false, false, 110),
                // CHITCHAT: 跳过检索
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_CHITCHAT, false, List.of(), 0, 3, false, false, false, false, 0),
                // 无效用例不计入正常分母
                new EvalCaseObservation(KnowsRagEvalCase.CASE_TYPE_NORMAL, true, List.of(), 0, 3, false, false, false, false, 0)
        );

        MetricsSummary summary = calculator.evaluate(observations);
        assertEquals(6, summary.caseTotal());
        assertEquals(2, summary.normalValidCount());
        assertEquals(1, summary.caseInvalid());
        assertEquals(new BigDecimal("0.7500"), summary.recallAt5());
        assertEquals(new BigDecimal("1.0000"), summary.recallAt10());
        assertEquals(new BigDecimal("0.7500"), summary.mrrAt10());
        assertTrue(summary.ndcgAt10().compareTo(new BigDecimal("0.7000")) > 0);
        assertEquals(new BigDecimal("0.5000"), summary.rerankDegradeRate());
        assertEquals(new BigDecimal("0.5000"), summary.noAnswerRejectRate());
        assertEquals(new BigDecimal("0.0000"), summary.leakRate());
        assertEquals(300, summary.p95Ms());
    }

    @Test
    void gateChecker_shouldPassQualifiedReportAndFailOnAnyViolatedThreshold() {
        KnowsRagEvalReport baseline = new KnowsRagEvalReport();
        baseline.setRecallAt10(new BigDecimal("0.7000"));

        KnowsRagEvalReport good = new KnowsRagEvalReport();
        good.setRecallAt10(new BigDecimal("0.8800")); // (0.88-0.70)/0.70 = 25.7% >= 15%
        good.setLeakRate(new BigDecimal("0.0000"));
        good.setP95Ms(620);

        GateCheckResult passRes = gateChecker.check(good, baseline, GateThresholds.defaults());
        assertTrue(passRes.passed());
        assertTrue(passRes.failures().isEmpty());

        // 越权泄漏非零必败
        KnowsRagEvalReport leaked = new KnowsRagEvalReport();
        leaked.setRecallAt10(new BigDecimal("0.9200"));
        leaked.setLeakRate(new BigDecimal("0.0500"));
        leaked.setP95Ms(400);
        GateCheckResult leakRes = gateChecker.check(leaked);
        assertFalse(leakRes.passed());
        assertTrue(leakRes.failures().stream().anyMatch(m -> m.contains("越权泄漏率")));

        // Recall@10 不足 + P95 超标 + 基线相对提升不足
        KnowsRagEvalReport bad = new KnowsRagEvalReport();
        bad.setRecallAt10(new BigDecimal("0.7500"));
        bad.setLeakRate(new BigDecimal("0.0000"));
        bad.setP95Ms(1800);
        GateCheckResult badRes = gateChecker.check(bad, baseline, GateThresholds.defaults());
        assertFalse(badRes.passed());
        assertEquals(3, badRes.failures().size());
    }
}
