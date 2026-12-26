package com.ruoyi.knows.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * M5 核心业务指标 Micrometer 实现：严格低基数标签归一化，杜绝 userId/sessionId/turnId/ip 造成时间序列爆炸。
 */
@Primary
@Service
public class KnowsObservabilityMetrics implements KnowsMetrics {

    private final MeterRegistry registry;

    public KnowsObservabilityMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void recordAiRequest(String provider, String model, String capability, String outcome, long durationMs) {
        if (registry == null) return;
        String p = safeTag(provider, "unknown");
        String m = safeTag(model, "unknown");
        String c = safeTag(capability, "chat");
        String o = safeTag(outcome, "unknown");
        Counter.builder(AI_REQUESTS_TOTAL)
                .tag("provider", p)
                .tag("model", m)
                .tag("capability", c)
                .tag("outcome", o)
                .register(registry)
                .increment();
        Timer.builder(AI_DURATION_SECONDS)
                .tag("provider", p)
                .tag("capability", c)
                .tag("outcome", o)
                .publishPercentileHistogram(true)
                .register(registry)
                .record(Math.max(0L, durationMs), TimeUnit.MILLISECONDS);
    }

    @Override
    public void recordAiTtft(String provider, String model, long ttftMs) {
        if (registry == null || ttftMs < 0L) return;
        Timer.builder(AI_TTFT_SECONDS)
                .tag("provider", safeTag(provider, "unknown"))
                .tag("model", safeTag(model, "unknown"))
                .publishPercentileHistogram(true)
                .register(registry)
                .record(ttftMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public void recordAiFallback(String capability, String fromProvider, String toProvider, String reason) {
        if (registry == null) return;
        Counter.builder(AI_FALLBACK_TOTAL)
                .tag("capability", safeTag(capability, "chat"))
                .tag("from_provider", safeTag(fromProvider, "unknown"))
                .tag("to_provider", safeTag(toProvider, "unknown"))
                .tag("reason", safeTag(reason, "error"))
                .register(registry)
                .increment();
    }

    @Override
    public void recordAiUsage(String provider, String model, long promptTokens, long completionTokens, long costMicros) {
        if (registry == null) return;
        String p = safeTag(provider, "unknown");
        String m = safeTag(model, "unknown");
        if (promptTokens > 0L) {
            Counter.builder(AI_TOKENS_TOTAL)
                    .tag("provider", p)
                    .tag("model", m)
                    .tag("direction", "prompt")
                    .register(registry)
                    .increment(promptTokens);
        }
        if (completionTokens > 0L) {
            Counter.builder(AI_TOKENS_TOTAL)
                    .tag("provider", p)
                    .tag("model", m)
                    .tag("direction", "completion")
                    .register(registry)
                    .increment(completionTokens);
        }
        if (costMicros > 0L) {
            Counter.builder(AI_COST_MICROS_TOTAL)
                    .tag("provider", p)
                    .tag("model", m)
                    .register(registry)
                    .increment(costMicros);
        }
    }

    @Override
    public void recordSseEvent(String action) {
        if (registry == null) return;
        Counter.builder(SSE_EVENTS_TOTAL)
                .tag("action", safeTag(action, "unknown"))
                .register(registry)
                .increment();
    }

    @Override
    public void recordQueueTask(String stream, String taskType, String outcome) {
        if (registry == null) return;
        Counter.builder(QUEUE_TASKS_TOTAL)
                .tag("stream", safeTag(stream, "default"))
                .tag("task_type", safeTag(taskType, "unknown"))
                .tag("outcome", safeTag(outcome, "unknown"))
                .register(registry)
                .increment();
    }

    @Override
    public void recordRagRetrieve(boolean degraded, long durationMs) {
        if (registry == null) return;
        Timer.builder(RAG_RETRIEVE_DURATION_SECONDS)
                .tag("degraded", String.valueOf(degraded))
                .publishPercentileHistogram(true)
                .register(registry)
                .record(Math.max(0L, durationMs), TimeUnit.MILLISECONDS);
    }

    @Override
    public void recordRagDegraded(String stage, String reason) {
        if (registry == null) return;
        Counter.builder(RAG_DEGRADED_TOTAL)
                .tag("stage", safeTag(stage, "unknown"))
                .tag("reason", safeTag(reason, "unknown"))
                .register(registry)
                .increment();
    }

    @Override
    public void recordRagVisibilityFiltered(String stage, int droppedCount) {
        if (registry == null || droppedCount <= 0) return;
        Counter.builder(RAG_VISIBILITY_FILTERED_TOTAL)
                .tag("stage", safeTag(stage, "post_db_recheck"))
                .register(registry)
                .increment(droppedCount);
    }

    @Override
    public void recordRateLimit(String rule, String dimension, String outcome) {
        if (registry == null) return;
        Counter.builder(RATE_LIMIT_REQUESTS_TOTAL)
                .tag("rule", safeTag(rule, "default"))
                .tag("dimension", safeTag(dimension, "ip"))
                .tag("outcome", safeTag(outcome, "unknown"))
                .register(registry)
                .increment();
    }

    /** 归一化标签值：仅保留字母/数字/下划线/短横/点，超长截断至 48 字符，杜绝高基数噪声 */
    public static String safeTag(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String trimmed = raw.trim().toLowerCase().replaceAll("[^a-z0-9._-]", "_");
        if (trimmed.isEmpty()) {
            return fallback;
        }
        return trimmed.length() <= 48 ? trimmed : trimmed.substring(0, 48);
    }
}
