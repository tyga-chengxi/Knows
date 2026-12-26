package com.ruoyi.knows.ai.budget;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.domain.KnowsAiPriceRule;
import com.ruoyi.knows.domain.KnowsAiUsageLedger;
import com.ruoyi.knows.mapper.KnowsAiPriceRuleMapper;
import com.ruoyi.knows.mapper.KnowsAiUsageLedgerMapper;
import com.ruoyi.knows.observability.KnowsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * M2 AI 调用计量与成本台账服务：记录每次物理尝试的 Token/成本并同步平台预算护栏，
 * 向管理后台提供按日/模型/能力汇总接口数据。
 */
@Service
public class AiUsageLedgerService {

    private static final Logger log = LoggerFactory.getLogger(AiUsageLedgerService.class);
    private static final Cache<String, Optional<KnowsAiPriceRule>> PRICE_CACHE =
            CacheUtil.newTimedCache(5 * 60 * 1000L);

    private final KnowsAiUsageLedgerMapper ledgerMapper;
    private final KnowsAiPriceRuleMapper priceRuleMapper;
    private final AiPlatformBudgetGuard budgetGuard;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public AiUsageLedgerService(KnowsAiUsageLedgerMapper ledgerMapper,
                                KnowsAiPriceRuleMapper priceRuleMapper,
                                AiPlatformBudgetGuard budgetGuard) {
        this.ledgerMapper = ledgerMapper;
        this.priceRuleMapper = priceRuleMapper;
        this.budgetGuard = budgetGuard;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    /** 写入一条物理尝试台账并累加平台预算；台账落库异常只记告警不阻断主流程 */
    public long recordAttempt(AttemptRecord record) {
        if (record == null) {
            return 0L;
        }
        AiUsage usage = record.usage() == null ? AiUsage.empty() : record.usage();
        KnowsAiPriceRule rule = resolveActivePrice(record.provider(), record.model());
        long costMicros = AiCostCalculator.computeMicros(usage, rule);
        metrics.recordAiUsage(record.provider(), record.model(),
                usage.promptTokens(), usage.completionTokens(), costMicros);

        KnowsAiUsageLedger entity = new KnowsAiUsageLedger();
        entity.setTurnId(record.turnId());
        entity.setTaskId(record.taskId());
        entity.setSessionId(safeStr(record.sessionId(), 64));
        entity.setUserId(record.userId());
        entity.setCapability(safeStr(record.capability(), 32));
        entity.setProvider(safeStr(record.provider(), 32));
        entity.setModel(safeStr(record.model(), 64));
        entity.setAttemptNo(Math.max(1, record.attemptNo()));
        entity.setPromptTokens(usage.promptTokens());
        entity.setCompletionTokens(usage.completionTokens());
        entity.setTotalTokens(usage.totalTokens());
        entity.setEstimated(usage.estimated() ? 1 : 0);
        entity.setCostMicros(costMicros);
        entity.setPriceVersion(rule == null ? "" : safeStr(rule.getPriceVersion(), 32));
        entity.setLatencyMs((int) Math.min(Integer.MAX_VALUE, Math.max(0L, record.latencyMs())));
        entity.setTtftMs(record.ttftMs() == null ? null : (int) Math.min(Integer.MAX_VALUE, Math.max(0L, record.ttftMs())));
        entity.setStatus(safeStr(record.status(), 16));
        entity.setErrorCode(safeStr(record.errorCode(), 64));
        entity.setTraceId(safeStr(record.traceId(), 64));
        entity.setCreatedAt(new Date());

        try {
            ledgerMapper.insert(entity);
            if (costMicros > 0L) {
                budgetGuard.recordCostMicros(costMicros);
            }
        } catch (Exception e) {
            log.warn("写入 AI 成本台账失败 provider={} model={} status={}: {}",
                    record.provider(), record.model(), record.status(), e.getMessage());
        }
        return costMicros;
    }

    /** 汇总指定日期区间的用量与成本（默认最近 7 天） */
    public Map<String, Object> summarize(LocalDate fromDate, LocalDate toDate) {
        LocalDate end = toDate == null ? LocalDate.now() : toDate;
        LocalDate start = fromDate == null ? end.minusDays(6) : fromDate;
        if (start.isAfter(end)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        Date from = Date.from(start.atStartOfDay(ZoneId.systemDefault()).toInstant());
        Date to = Date.from(end.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().minusMillis(1));

        Map<String, Object> totals = ledgerMapper.summarizeTotals(from, to);
        List<Map<String, Object>> breakdown = ledgerMapper.summarizeByGroup(from, to);
        long totalMicros = totals != null && totals.get("costMicros") instanceof Number n ? n.longValue() : 0L;

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("from", start.toString());
        resp.put("to", end.toString());
        resp.put("totals", totals == null ? Map.of() : totals);
        resp.put("totalCostYuan", AiCostCalculator.toYuan(totalMicros));
        resp.put("breakdown", breakdown == null ? List.of() : breakdown);
        return resp;
    }

    private KnowsAiPriceRule resolveActivePrice(String provider, String model) {
        if (provider == null || provider.isBlank() || model == null || model.isBlank()) {
            return null;
        }
        String key = provider.trim() + ":" + model.trim();
        Optional<KnowsAiPriceRule> cached = PRICE_CACHE.get(key, () -> {
            try {
                KnowsAiPriceRule rule = priceRuleMapper.selectOne(new LambdaQueryWrapper<KnowsAiPriceRule>()
                        .eq(KnowsAiPriceRule::getProvider, provider.trim())
                        .eq(KnowsAiPriceRule::getModel, model.trim())
                        .eq(KnowsAiPriceRule::getStatus, "0")
                        .orderByDesc(KnowsAiPriceRule::getRuleId)
                        .last("LIMIT 1"));
                return Optional.ofNullable(rule);
            } catch (Exception e) {
                return Optional.empty();
            }
        });
        return cached == null ? null : cached.orElse(null);
    }

    private static String safeStr(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        String s = value.trim();
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    public record AttemptRecord(
            Long turnId,
            Long taskId,
            String sessionId,
            Long userId,
            String capability,
            String provider,
            String model,
            int attemptNo,
            AiUsage usage,
            long latencyMs,
            Long ttftMs,
            String status,
            String errorCode,
            String traceId
    ) {
    }
}
