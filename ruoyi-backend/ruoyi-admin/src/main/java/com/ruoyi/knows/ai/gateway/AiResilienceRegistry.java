package com.ruoyi.knows.ai.gateway;

import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.CancellationException;

/**
 * M2 AI Gateway Resilience4j 注册中心：按 {@code provider:capability} 隔离熔断器与信号量并发槽。
 *
 * <p>用户主动取消（{@link CancellationException}）与平台预算拦截（{@link AiBudgetExceededException}）
 * 不计入供应商熔断失败率，防止误熔断正常上游。</p>
 */
@Component
public class AiResilienceRegistry {

    private final KnowsAiGatewayConfig config;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final BulkheadRegistry bulkheadRegistry;

    public AiResilienceRegistry(KnowsAiGatewayConfig config) {
        this.config = config;
        KnowsAiGatewayConfig.Gateway gw = config == null ? new KnowsAiGatewayConfig.Gateway() : config.getGateway();
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .failureRateThreshold(Math.max(1f, Math.min(100f, gw.getCircuitFailureRate())))
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(Math.max(5, gw.getCircuitSlidingWindow()))
                .minimumNumberOfCalls(Math.max(2, gw.getCircuitMinimumCalls()))
                .permittedNumberOfCallsInHalfOpenState(Math.max(1, gw.getCircuitHalfOpenCalls()))
                .waitDurationInOpenState(Duration.ofSeconds(Math.max(5, gw.getCircuitOpenSeconds())))
                .ignoreExceptions(CancellationException.class, AiBudgetExceededException.class,
                        IllegalArgumentException.class)
                .build();
        this.circuitBreakerRegistry = CircuitBreakerRegistry.of(cbConfig);
        this.bulkheadRegistry = BulkheadRegistry.ofDefaults();
    }

    public CircuitBreaker circuitBreaker(String provider, String capability) {
        return circuitBreakerRegistry.circuitBreaker(key(provider, capability));
    }

    public java.util.Collection<CircuitBreaker> allCircuitBreakers() {
        return circuitBreakerRegistry.getAllCircuitBreakers();
    }

    public Bulkhead bulkhead(String provider, String capability) {
        String key = key(provider, capability);
        int maxConcurrent = resolveConcurrency(capability);
        BulkheadConfig bhConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(Math.max(1, maxConcurrent))
                .maxWaitDuration(Duration.ZERO)
                .build();
        return bulkheadRegistry.bulkhead(key, bhConfig);
    }

    private int resolveConcurrency(String capability) {
        KnowsAiGatewayConfig.Gateway gw = config == null ? new KnowsAiGatewayConfig.Gateway() : config.getGateway();
        if (AiEmbedRequest.CAP_EMBED.equalsIgnoreCase(capability)) {
            return gw.getEmbedConcurrency();
        }
        if (AiRerankRequest.CAP_RERANK.equalsIgnoreCase(capability)) {
            return gw.getRerankConcurrency();
        }
        return gw.getChatConcurrency();
    }

    private static String key(String provider, String capability) {
        return (provider == null ? "unknown" : provider.trim()) + ":"
                + (capability == null ? "chat" : capability.trim());
    }
}
