package com.ruoyi.knows.m2.ai;

import com.ruoyi.knows.ai.budget.AiCostCalculator;
import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard;
import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard.BudgetCheckStatus;
import com.ruoyi.knows.ai.gateway.AiBudgetExceededException;
import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.ai.gateway.TokenEstimator;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import com.ruoyi.knows.domain.KnowsAiPriceRule;
import com.ruoyi.knows.mapper.KnowsAiUsageLedgerMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * M2 L1 纯逻辑测试：Token 中英文估算、micros 整数成本精度与平台预算 80% 预警/100% 阻断判定。
 */
class TokenCostAndBudgetTest {

    @Test
    void tokenEstimator_shouldHandleCjkAsciiMixedAndPrompt() {
        assertEquals(0, TokenEstimator.estimateText(null));
        assertEquals(0, TokenEstimator.estimateText(""));
        // 5 个中文字符：ceil(5 * 0.7 = 3.5) = 4
        assertEquals(4, TokenEstimator.estimateText("数据库索引"));
        // 12 个 ASCII 字符：ceil(12 * 0.25) = 3
        assertEquals(3, TokenEstimator.estimateText("HelloWorld!!"));
        // 中英混合非空至少为 1
        assertTrue(TokenEstimator.estimateText("Java并发ConcurrentHashMap") > 5);

        Prompt prompt = new Prompt(List.of(new SystemMessage("面试官系统提示"), new UserMessage("Redis持久化")));
        assertTrue(TokenEstimator.estimatePrompt(prompt) > TokenEstimator.estimateText("面试官系统提示Redis持久化"));
        assertEquals(0, TokenEstimator.estimateTexts(List.of()));
    }

    @Test
    void aiCostCalculator_shouldComputeExactMicrosAndMinimumFloor() {
        // 输入 2.4 元/百万 (2_400_000 micros), 输出 9.6 元/百万 (9_600_000 micros)
        KnowsAiPriceRule rule = new KnowsAiPriceRule();
        rule.setInputMicrosPerMillion(2_400_000L);
        rule.setOutputMicrosPerMillion(9_600_000L);

        // 1000 input + 500 output = 2400 + 4800 = 7200 micros = 0.007200 元
        long micros = AiCostCalculator.computeMicros(AiUsage.actual(1000, 500, 1500), rule);
        assertEquals(7200L, micros);
        assertEquals(new BigDecimal("0.007200"), AiCostCalculator.toYuan(micros));

        // 极小正消耗向上保留 1 micro
        assertEquals(1L, AiCostCalculator.computeMicros(1, 0, 100_000L, 0L));
        // 零消耗或空规则返回 0
        assertEquals(0L, AiCostCalculator.computeMicros(0, 0, 2_400_000L, 9_600_000L));
        assertEquals(0L, AiCostCalculator.computeMicros(AiUsage.actual(100, 50, 150), null));
    }

    @Test
    void budgetGuard_shouldEvaluateWarningAndExceededThresholds() {
        long dailyLimit = 50_000_000L; // 50 元
        assertEquals(BudgetCheckStatus.OK, AiPlatformBudgetGuard.evaluateRatio(0L, dailyLimit));
        assertEquals(BudgetCheckStatus.OK, AiPlatformBudgetGuard.evaluateRatio(39_999_999L, dailyLimit));
        assertEquals(BudgetCheckStatus.WARNING, AiPlatformBudgetGuard.evaluateRatio(40_000_000L, dailyLimit));
        assertEquals(BudgetCheckStatus.WARNING, AiPlatformBudgetGuard.evaluateRatio(49_999_999L, dailyLimit));
        assertEquals(BudgetCheckStatus.EXCEEDED, AiPlatformBudgetGuard.evaluateRatio(50_000_000L, dailyLimit));
        assertEquals(BudgetCheckStatus.EXCEEDED, AiPlatformBudgetGuard.evaluateRatio(60_000_000L, dailyLimit));
        assertEquals(BudgetCheckStatus.OK, AiPlatformBudgetGuard.evaluateRatio(999L, 0L));
    }

    @Test
    void budgetGuard_enforceModeBlocksAt100PercentWhileWarnOnlyAllows() {
        KnowsAiUsageLedgerMapper ledgerMapper = mock(KnowsAiUsageLedgerMapper.class);
        when(ledgerMapper.sumCostMicrosSince(any())).thenReturn(50_000_000L);

        KnowsAiGatewayConfig enforceCfg = new KnowsAiGatewayConfig();
        enforceCfg.getBudget().setEnabled(true);
        enforceCfg.getBudget().setMode("enforce");
        enforceCfg.getBudget().setDailyMicros(50_000_000L);
        enforceCfg.getBudget().setMonthlyMicros(1_000_000_000L);

        AiPlatformBudgetGuard enforceGuard = new AiPlatformBudgetGuard(enforceCfg, null, ledgerMapper);
        AiBudgetExceededException ex = assertThrows(AiBudgetExceededException.class,
                () -> enforceGuard.checkAndAcquire(100L));
        assertEquals("daily", ex.getWindow());
        assertEquals(429, ex.getHttpStatus());

        KnowsAiGatewayConfig warnCfg = new KnowsAiGatewayConfig();
        warnCfg.getBudget().setEnabled(true);
        warnCfg.getBudget().setMode("warn-only");
        warnCfg.getBudget().setDailyMicros(50_000_000L);
        warnCfg.getBudget().setMonthlyMicros(1_000_000_000L);

        AiPlatformBudgetGuard warnGuard = new AiPlatformBudgetGuard(warnCfg, null, ledgerMapper);
        try (AiPlatformBudgetGuard.Permit permit = warnGuard.checkAndAcquire(100L)) {
            assertNotNull(permit);
        }
    }
}
