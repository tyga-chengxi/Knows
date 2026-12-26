package com.ruoyi.knows.ai.budget;

import com.ruoyi.knows.ai.gateway.AiBudgetExceededException;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import com.ruoyi.knows.mapper.KnowsAiUsageLedgerMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M2 平台级 AI 成本预算与并发护栏（严格独立于 sys_role 角色配额 {@code QuotaRateLimiter}）。
 *
 * <p>支持 {@code warn-only}（仅告警灰度）与 {@code enforce}（100% 触线硬阻断 429）；
 * 触达 80% 输出 WARN 告警日志，触达 100% 输出 ERROR 告警并在 enforce 模式下拦截。</p>
 */
@Component
public class AiPlatformBudgetGuard {

    private static final Logger log = LoggerFactory.getLogger(AiPlatformBudgetGuard.class);
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyyMM");
    private static final double WARN_RATIO = 0.8d;

    private final KnowsAiGatewayConfig config;
    private final StringRedisTemplate coreTemplate;
    private final KnowsAiUsageLedgerMapper ledgerMapper;
    private final ConcurrentHashMap<Long, Semaphore> userSemaphores = new ConcurrentHashMap<>();

    public AiPlatformBudgetGuard(KnowsAiGatewayConfig config,
                                 @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                                 KnowsAiUsageLedgerMapper ledgerMapper) {
        this.config = config;
        this.coreTemplate = coreTemplate;
        this.ledgerMapper = ledgerMapper;
    }

    /** 调用前检查平台日/月预算并申请单用户并发槽；返回需在终态关闭的并发许可 */
    public Permit checkAndAcquire(Long userId) {
        KnowsAiGatewayConfig.Budget budget = config == null ? null : config.getBudget();
        if (budget == null || !budget.isEnabled()) {
            return Permit.NOOP;
        }
        checkWindow("daily", dayKey(), budget.getDailyMicros(), startOfDay(), budget.isEnforceMode());
        checkWindow("monthly", monthKey(), budget.getMonthlyMicros(), startOfMonth(), budget.isEnforceMode());

        int maxPerUser = budget.getMaxUserConcurrency();
        if (userId == null || maxPerUser <= 0) {
            return Permit.NOOP;
        }
        Semaphore semaphore = userSemaphores.computeIfAbsent(userId, k -> new Semaphore(maxPerUser));
        if (!semaphore.tryAcquire()) {
            throw new AiGatewayException(AiGatewayException.CODE_CONCURRENCY_LIMITED,
                    "当前同时进行的 AI 请求过多，请稍后重试", true, 429);
        }
        return new Permit(semaphore);
    }

    /** 累加本次调用产生的成本 micros 到 Redis core 预算计数器 */
    public void recordCostMicros(long costMicros) {
        if (costMicros <= 0L || config == null || config.getBudget() == null || !config.getBudget().isEnabled()) {
            return;
        }
        incrementKey(dayKey(), costMicros, Duration.ofDays(2));
        incrementKey(monthKey(), costMicros, Duration.ofDays(35));
    }

    /** 供纯逻辑与运维检查：评估某窗口预算占用比与状态 */
    public static BudgetCheckStatus evaluateRatio(long usedMicros, long limitMicros) {
        if (limitMicros <= 0L) {
            return BudgetCheckStatus.OK;
        }
        if (usedMicros >= limitMicros) {
            return BudgetCheckStatus.EXCEEDED;
        }
        if ((double) usedMicros / (double) limitMicros >= WARN_RATIO) {
            return BudgetCheckStatus.WARNING;
        }
        return BudgetCheckStatus.OK;
    }

    private void checkWindow(String window, String redisKey, long limitMicros, Date dbSince, boolean enforce) {
        if (limitMicros <= 0L) {
            return;
        }
        long used = readUsedMicros(redisKey, dbSince);
        BudgetCheckStatus status = evaluateRatio(used, limitMicros);
        if (status == BudgetCheckStatus.WARNING) {
            log.warn("平台 AI {} 成本预算已达 80% 预警线: usedMicros={}/{}", window, used, limitMicros);
        } else if (status == BudgetCheckStatus.EXCEEDED) {
            log.error("平台 AI {} 成本预算已触达 100% 上限(enforce={}): usedMicros={}/{}",
                    window, enforce, used, limitMicros);
            if (enforce) {
                throw new AiBudgetExceededException(window, used, limitMicros);
            }
        }
    }

    private long readUsedMicros(String redisKey, Date dbSince) {
        if (coreTemplate != null) {
            try {
                String val = coreTemplate.opsForValue().get(redisKey);
                if (val != null && !val.isBlank()) {
                    return Long.parseLong(val.trim());
                }
            } catch (Exception e) {
                log.warn("读取 Redis AI 预算计数失败，回落数据库汇总: key={}, err={}", redisKey, e.toString());
            }
        }
        long dbSum = 0L;
        if (ledgerMapper != null) {
            Long sum = ledgerMapper.sumCostMicrosSince(dbSince);
            dbSum = sum == null ? 0L : Math.max(0L, sum);
        }
        if (coreTemplate != null && dbSum > 0L) {
            try {
                coreTemplate.opsForValue().setIfAbsent(redisKey, String.valueOf(dbSum), Duration.ofDays(2));
            } catch (Exception ignored) {
                // 回填缓存失败不影响检查
            }
        }
        return dbSum;
    }

    private void incrementKey(String key, long delta, Duration ttl) {
        if (coreTemplate == null) {
            return;
        }
        try {
            Long total = coreTemplate.opsForValue().increment(key, delta);
            if (total != null && total == delta) {
                coreTemplate.expire(key, ttl);
            }
        } catch (Exception e) {
            log.warn("累加 Redis AI 预算计数失败: key={}, err={}", key, e.toString());
        }
    }

    private static String dayKey() {
        return "knows:ai:budget:day:" + LocalDate.now().format(DAY_FMT);
    }

    private static String monthKey() {
        return "knows:ai:budget:month:" + LocalDate.now().format(MONTH_FMT);
    }

    private static Date startOfDay() {
        return Date.from(LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private static Date startOfMonth() {
        return Date.from(LocalDate.now().withDayOfMonth(1).atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    public enum BudgetCheckStatus {
        OK, WARNING, EXCEEDED
    }

    public static final class Permit implements AutoCloseable {
        public static final Permit NOOP = new Permit(null);

        private final Semaphore semaphore;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Permit(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void close() {
            if (semaphore != null && released.compareAndSet(false, true)) {
                semaphore.release();
            }
        }
    }
}
