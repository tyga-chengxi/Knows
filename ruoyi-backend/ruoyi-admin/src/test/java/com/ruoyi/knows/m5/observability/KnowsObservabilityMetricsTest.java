package com.ruoyi.knows.m5.observability;

import com.ruoyi.knows.ai.gateway.AiResilienceRegistry;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.observability.KnowsMetrics;
import com.ruoyi.knows.observability.KnowsObservabilityMetrics;
import com.ruoyi.knows.observability.KnowsQueueMetricsBinder;
import com.ruoyi.knows.turn.TurnSseSubscriptionLimiter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M5 L1 纯逻辑测试：KnowsObservabilityMetrics 全域指标埋点、低基数标签归一化与 KnowsQueueMetricsBinder Gauge 绑定。
 */
class KnowsObservabilityMetricsTest {

    @Test
    void businessMetrics_shouldRecordAiSseQueueRagAndRateLimitCountersAndTimers() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        KnowsObservabilityMetrics metrics = new KnowsObservabilityMetrics(registry);

        metrics.recordAiRequest("DashScope", "qwen-max", "chat", "succeeded", 420L);
        metrics.recordAiTtft("DashScope", "qwen-max", 120L);
        metrics.recordAiFallback("chat", "dashscope", "openai-compat", "timeout");
        metrics.recordAiUsage("dashscope", "qwen-max", 300L, 150L, 12500L);
        metrics.recordSseEvent("connect");
        metrics.recordSseEvent("resume");
        metrics.recordQueueTask("AI_TURN", "AI_TURN", "succeeded");
        metrics.recordRagRetrieve(true, 180L);
        metrics.recordRagDegraded("rerank", "rerank_timeout");
        metrics.recordRagVisibilityFiltered("post_db_recheck", 3);
        metrics.recordRateLimit("auth", "ip", "blocked");

        assertEquals(1.0, registry.get(KnowsMetrics.AI_REQUESTS_TOTAL)
                .tag("provider", "dashscope").tag("outcome", "succeeded").counter().count());
        assertEquals(1L, registry.get(KnowsMetrics.AI_DURATION_SECONDS)
                .tag("provider", "dashscope").timer().count());
        assertEquals(1L, registry.get(KnowsMetrics.AI_TTFT_SECONDS)
                .tag("model", "qwen-max").timer().count());
        assertEquals(1.0, registry.get(KnowsMetrics.AI_FALLBACK_TOTAL)
                .tag("from_provider", "dashscope").tag("to_provider", "openai-compat").counter().count());
        assertEquals(300.0, registry.get(KnowsMetrics.AI_TOKENS_TOTAL)
                .tag("direction", "prompt").counter().count());
        assertEquals(150.0, registry.get(KnowsMetrics.AI_TOKENS_TOTAL)
                .tag("direction", "completion").counter().count());
        assertEquals(12500.0, registry.get(KnowsMetrics.AI_COST_MICROS_TOTAL).counter().count());
        assertEquals(1.0, registry.get(KnowsMetrics.SSE_EVENTS_TOTAL).tag("action", "resume").counter().count());
        assertEquals(1.0, registry.get(KnowsMetrics.QUEUE_TASKS_TOTAL).tag("outcome", "succeeded").counter().count());
        assertEquals(1L, registry.get(KnowsMetrics.RAG_RETRIEVE_DURATION_SECONDS).tag("degraded", "true").timer().count());
        assertEquals(1.0, registry.get(KnowsMetrics.RAG_DEGRADED_TOTAL).tag("stage", "rerank").counter().count());
        assertEquals(3.0, registry.get(KnowsMetrics.RAG_VISIBILITY_FILTERED_TOTAL).counter().count());
        assertEquals(1.0, registry.get(KnowsMetrics.RATE_LIMIT_REQUESTS_TOTAL)
                .tag("rule", "auth").tag("outcome", "blocked").counter().count());
    }

    @Test
    void safeTag_shouldNormalizeAndCapLength() {
        assertEquals("unknown", KnowsObservabilityMetrics.safeTag("  ", "unknown"));
        assertEquals("qwen-max_v2", KnowsObservabilityMetrics.safeTag(" Qwen-Max/V2 ", "unknown"));
        String longTag = KnowsObservabilityMetrics.safeTag("a".repeat(80), "unknown");
        assertEquals(48, longTag.length());
    }

    @Test
    void queueMetricsBinder_shouldBindLiveSseAndCircuitBreakerStateGauges() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        KnowsTurnConfig turnCfg = new KnowsTurnConfig();
        turnCfg.setMaxSsePerInstance(10);
        turnCfg.setMaxSsePerUser(5);
        TurnSseSubscriptionLimiter limiter = new TurnSseSubscriptionLimiter(turnCfg);
        AiResilienceRegistry resilience = new AiResilienceRegistry(new KnowsAiGatewayConfig());
        CircuitBreaker cb = resilience.circuitBreaker("dashscope", "chat");

        KnowsQueueMetricsBinder binder = new KnowsQueueMetricsBinder(
                registry,
                new SimpleProvider<>(limiter),
                null, null, null,
                new SimpleProvider<>(resilience),
                false);
        binder.bindGauges();

        assertEquals(0.0, registry.get(KnowsMetrics.SSE_ACTIVE_CONNECTIONS).gauge().value());
        try (TurnSseSubscriptionLimiter.Lease ignored = limiter.acquire(101L)) {
            assertEquals(1.0, registry.get(KnowsMetrics.SSE_ACTIVE_CONNECTIONS).gauge().value());
        }
        assertEquals(0.0, registry.get(KnowsMetrics.SSE_ACTIVE_CONNECTIONS).gauge().value());

        assertEquals(0.0, registry.get(KnowsMetrics.AI_CIRCUIT_STATE)
                .tag("provider", "dashscope").tag("capability", "chat").gauge().value());
        cb.transitionToOpenState();
        assertEquals(2.0, registry.get(KnowsMetrics.AI_CIRCUIT_STATE)
                .tag("provider", "dashscope").tag("capability", "chat").gauge().value());
        cb.transitionToHalfOpenState();
        assertEquals(1.0, registry.get(KnowsMetrics.AI_CIRCUIT_STATE)
                .tag("provider", "dashscope").tag("capability", "chat").gauge().value());
    }

    private record SimpleProvider<T>(T instance) implements org.springframework.beans.factory.ObjectProvider<T> {
        @Override
        public T getObject(Object... args) {
            return instance;
        }

        @Override
        public T getIfAvailable() {
            return instance;
        }

        @Override
        public T getIfUnique() {
            return instance;
        }

        @Override
        public T getObject() {
            return instance;
        }
    }
}
