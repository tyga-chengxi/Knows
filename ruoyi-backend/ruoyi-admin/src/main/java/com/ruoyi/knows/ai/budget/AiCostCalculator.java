package com.ruoyi.knows.ai.budget;

import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.domain.KnowsAiPriceRule;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * M2 AI 成本计算器（纯静态 micros 整数计算，杜绝浮点精度漂移，L1 零库可测）。
 *
 * <p>单位约定：1 元（CNY）= 1,000,000 micros；单价字段为每百万 Token 的 micros 价格。</p>
 */
public final class AiCostCalculator {

    public static final long MICROS_PER_UNIT = 1_000_000L;
    private static final BigInteger ONE_MILLION = BigInteger.valueOf(MICROS_PER_UNIT);
    private static final BigInteger HALF_MILLION = BigInteger.valueOf(MICROS_PER_UNIT / 2L);

    private AiCostCalculator() {
    }

    public static long computeMicros(AiUsage usage, KnowsAiPriceRule rule) {
        if (usage == null || rule == null) {
            return 0L;
        }
        long inputPrice = rule.getInputMicrosPerMillion() == null ? 0L : Math.max(0L, rule.getInputMicrosPerMillion());
        long outputPrice = rule.getOutputMicrosPerMillion() == null ? 0L : Math.max(0L, rule.getOutputMicrosPerMillion());
        return computeMicros(usage.promptTokens(), usage.completionTokens(), inputPrice, outputPrice);
    }

    public static long computeMicros(int promptTokens, int completionTokens,
                                     long inputMicrosPerMillion, long outputMicrosPerMillion) {
        int safePrompt = Math.max(0, promptTokens);
        int safeCompletion = Math.max(0, completionTokens);
        long safeInPrice = Math.max(0L, inputMicrosPerMillion);
        long safeOutPrice = Math.max(0L, outputMicrosPerMillion);

        BigInteger numerator = BigInteger.valueOf(safePrompt).multiply(BigInteger.valueOf(safeInPrice))
                .add(BigInteger.valueOf(safeCompletion).multiply(BigInteger.valueOf(safeOutPrice)));
        if (numerator.signum() <= 0) {
            return 0L;
        }
        // 四舍五入到最近整数 micro，最小非零消耗按 1 micro 向上留痕
        BigInteger rounded = numerator.add(HALF_MILLION).divide(ONE_MILLION);
        if (rounded.signum() == 0) {
            return 1L;
        }
        return rounded.min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
    }

    /** 将 micros 整数转为保留 6 位小数的元展示值 */
    public static BigDecimal toYuan(long micros) {
        return BigDecimal.valueOf(micros)
                .divide(BigDecimal.valueOf(MICROS_PER_UNIT), 6, RoundingMode.HALF_UP);
    }
}
