package com.ruoyi.knows.observability;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.knows.ai.gateway.AiResilienceRegistry;
import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.mapper.KnowsTaskOutboxMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.turn.TurnSseSubscriptionLimiter;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.PendingMessagesSummary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * M5 实时状态 Gauge 绑定器：
 * - 活跃 SSE 连接数直绑 {@link TurnSseSubscriptionLimiter#activeInstanceCount()}；
 * - Outbox 待投/失败数与各 Redis Stream 长度/Pending 由后台定时轻量采样，绝不在 Prometheus 抓取线程同步打库；
 * - AI 熔断器状态（0=CLOSED / 1=HALF_OPEN / 2=OPEN）按 provider:capability 自动暴露。
 */
@Component
public class KnowsQueueMetricsBinder {

    private static final Logger log = LoggerFactory.getLogger(KnowsQueueMetricsBinder.class);

    private final MeterRegistry registry;
    private final TurnSseSubscriptionLimiter sseLimiter;
    private final KnowsTaskOutboxMapper outboxMapper;
    private final StringRedisTemplate coreTemplate;
    private final KnowsQueueConfig queueConfig;
    private final AiResilienceRegistry resilienceRegistry;
    private final boolean queueMetricsEnabled;

    private final AtomicLong outboxNew = new AtomicLong(0L);
    private final AtomicLong outboxFailed = new AtomicLong(0L);
    private final Map<TaskStream, AtomicLong> streamLengths = new EnumMap<>(TaskStream.class);
    private final Map<TaskStream, AtomicLong> streamPendings = new EnumMap<>(TaskStream.class);
    private final Set<String> registeredBreakers = ConcurrentHashMap.newKeySet();

    public KnowsQueueMetricsBinder(
            MeterRegistry registry,
            ObjectProvider<TurnSseSubscriptionLimiter> sseLimiterProvider,
            ObjectProvider<KnowsTaskOutboxMapper> outboxMapperProvider,
            @Qualifier("knowsCoreStringRedisTemplate") ObjectProvider<StringRedisTemplate> coreTemplateProvider,
            ObjectProvider<KnowsQueueConfig> queueConfigProvider,
            ObjectProvider<AiResilienceRegistry> resilienceRegistryProvider,
            @Value("${knows.observability.queue-metrics-enabled:true}") boolean queueMetricsEnabled) {
        this.registry = registry;
        this.sseLimiter = sseLimiterProvider == null ? null : sseLimiterProvider.getIfAvailable();
        this.outboxMapper = outboxMapperProvider == null ? null : outboxMapperProvider.getIfAvailable();
        this.coreTemplate = coreTemplateProvider == null ? null : coreTemplateProvider.getIfAvailable();
        this.queueConfig = queueConfigProvider == null ? null : queueConfigProvider.getIfAvailable();
        this.resilienceRegistry = resilienceRegistryProvider == null ? null : resilienceRegistryProvider.getIfAvailable();
        this.queueMetricsEnabled = queueMetricsEnabled;
    }

    @PostConstruct
    public void bindGauges() {
        if (registry == null) {
            return;
        }
        if (sseLimiter != null) {
            Gauge.builder(KnowsMetrics.SSE_ACTIVE_CONNECTIONS, sseLimiter, TurnSseSubscriptionLimiter::activeInstanceCount)
                    .description("当前实例活跃 SSE 订阅连接数")
                    .register(registry);
        }
        Gauge.builder(KnowsMetrics.QUEUE_OUTBOX_PENDING, outboxNew, AtomicLong::get)
                .tag("status", "NEW")
                .register(registry);
        Gauge.builder(KnowsMetrics.QUEUE_OUTBOX_PENDING, outboxFailed, AtomicLong::get)
                .tag("status", "FAILED")
                .register(registry);
        for (TaskStream stream : TaskStream.values()) {
            AtomicLong len = new AtomicLong(0L);
            AtomicLong pending = new AtomicLong(0L);
            streamLengths.put(stream, len);
            streamPendings.put(stream, pending);
            String streamName = KnowsObservabilityMetrics.safeTag(stream.name(), "default");
            Gauge.builder(KnowsMetrics.QUEUE_STREAM_LENGTH, len, AtomicLong::get)
                    .tag("stream", streamName)
                    .register(registry);
            Gauge.builder(KnowsMetrics.QUEUE_STREAM_PENDING, pending, AtomicLong::get)
                    .tag("stream", streamName)
                    .register(registry);
        }
        syncCircuitBreakerGauges();
    }

    @Scheduled(fixedDelayString = "${knows.observability.queue-metrics-interval-ms:30000}", initialDelay = 15000L)
    public void sampleQueueAndCircuitMetrics() {
        syncCircuitBreakerGauges();
        if (!queueMetricsEnabled) {
            return;
        }
        sampleOutbox();
        sampleStreams();
    }

    private void sampleOutbox() {
        if (outboxMapper == null) return;
        try {
            Long newCount = outboxMapper.selectCount(new LambdaQueryWrapper<KnowsTaskOutbox>()
                    .eq(KnowsTaskOutbox::getStatus, "NEW"));
            Long failedCount = outboxMapper.selectCount(new LambdaQueryWrapper<KnowsTaskOutbox>()
                    .eq(KnowsTaskOutbox::getStatus, "FAILED"));
            outboxNew.set(newCount == null ? 0L : newCount);
            outboxFailed.set(failedCount == null ? 0L : failedCount);
        } catch (Exception e) {
            log.debug("采样 Outbox 积压指标跳过: {}", e.getMessage());
        }
    }

    private void sampleStreams() {
        if (coreTemplate == null) return;
        String group = (queueConfig == null || queueConfig.getGroup() == null || queueConfig.getGroup().isBlank())
                ? "knows-worker" : queueConfig.getGroup().trim();
        for (TaskStream stream : TaskStream.values()) {
            try {
                Long len = coreTemplate.opsForStream().size(stream.streamKey());
                streamLengths.get(stream).set(len == null ? 0L : len);
                PendingMessagesSummary summary = coreTemplate.opsForStream().pending(stream.streamKey(), group);
                long pending = summary == null ? 0L : summary.getTotalPendingMessages();
                streamPendings.get(stream).set(pending);
            } catch (Exception e) {
                log.debug("采样 Stream 指标跳过 stream={}: {}", stream.streamKey(), e.getMessage());
            }
        }
    }

    public void syncCircuitBreakerGauges() {
        if (registry == null || resilienceRegistry == null) {
            return;
        }
        for (CircuitBreaker cb : resilienceRegistry.allCircuitBreakers()) {
            String name = cb.getName();
            if (!registeredBreakers.add(name)) {
                continue;
            }
            String[] parts = name.split(":", 2);
            String provider = KnowsObservabilityMetrics.safeTag(parts[0], "unknown");
            String capability = KnowsObservabilityMetrics.safeTag(parts.length > 1 ? parts[1] : "chat", "chat");
            Gauge.builder(KnowsMetrics.AI_CIRCUIT_STATE, cb, KnowsQueueMetricsBinder::circuitStateCode)
                    .tag("provider", provider)
                    .tag("capability", capability)
                    .register(registry);
        }
    }

    /** 0=CLOSED, 1=HALF_OPEN, 2=OPEN/FORCED_OPEN */
    public static double circuitStateCode(CircuitBreaker cb) {
        if (cb == null) return 0d;
        return switch (cb.getState()) {
            case HALF_OPEN -> 1d;
            case OPEN, FORCED_OPEN -> 2d;
            default -> 0d;
        };
    }
}
