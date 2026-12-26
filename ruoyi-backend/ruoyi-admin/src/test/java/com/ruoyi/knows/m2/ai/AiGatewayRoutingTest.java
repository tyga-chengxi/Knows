package com.ruoyi.knows.m2.ai;

import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard;
import com.ruoyi.knows.ai.budget.AiUsageLedgerService;
import com.ruoyi.knows.ai.gateway.AiChatRequest;
import com.ruoyi.knows.ai.gateway.AiEmbedRequest;
import com.ruoyi.knows.ai.gateway.AiEmbedResult;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.ai.gateway.AiMidStreamException;
import com.ruoyi.knows.ai.gateway.AiProviderAdapter;
import com.ruoyi.knows.ai.gateway.AiRerankRequest;
import com.ruoyi.knows.ai.gateway.AiRerankResult;
import com.ruoyi.knows.ai.gateway.AiResilienceRegistry;
import com.ruoyi.knows.ai.gateway.AiStreamChunk;
import com.ruoyi.knows.ai.gateway.AiUsage;
import com.ruoyi.knows.ai.gateway.DefaultAiGateway;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * M2 L1 纯逻辑测试：AI Gateway 主备降级、首 token 后不混答、取消不触发熔断与熔断快速失败。
 */
class AiGatewayRoutingTest {

    private static AiChatRequest sampleRequest() {
        return AiChatRequest.builder()
                .capability(AiChatRequest.CAP_CHAT)
                .prompt(new Prompt(List.of(new UserMessage("请介绍一下 JVM 垃圾回收算法"))))
                .userId(101L)
                .sessionId("s-test-1")
                .turnId(10L)
                .traceId("trace-1")
                .build();
    }

    private static KnowsAiGatewayConfig gatewayConfig(int minCalls, int slidingWindow, float failureRate) {
        KnowsAiGatewayConfig cfg = new KnowsAiGatewayConfig();
        cfg.getGateway().setCircuitMinimumCalls(minCalls);
        cfg.getGateway().setCircuitSlidingWindow(slidingWindow);
        cfg.getGateway().setCircuitFailureRate(failureRate);
        cfg.getGateway().setCircuitOpenSeconds(30);
        cfg.getBudget().setEnabled(false);
        return cfg;
    }

    private static AiPlatformBudgetGuard disabledBudgetGuard(KnowsAiGatewayConfig cfg) {
        return new AiPlatformBudgetGuard(cfg, null, null);
    }

    @Test
    void primaryFailsBeforeFirstToken_shouldFallbackToSecondaryAndRecordTwoAttempts() {
        KnowsAiGatewayConfig cfg = gatewayConfig(5, 10, 50f);
        AiResilienceRegistry registry = new AiResilienceRegistry(cfg);
        AiUsageLedgerService ledger = mock(AiUsageLedgerService.class);

        AtomicInteger primaryCalls = new AtomicInteger();
        AtomicInteger fallbackCalls = new AtomicInteger();

        AiProviderAdapter primary = new StubStreamProvider("dashscope", "qwen-max", req -> {
            primaryCalls.incrementAndGet();
            return Flux.error(new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR, "429 limit", true, 429));
        });
        AiProviderAdapter fallback = new StubStreamProvider("openai-compatible", "deepseek-chat", req -> {
            fallbackCalls.incrementAndGet();
            return Flux.just(
                    new AiStreamChunk("标记-清除", null, "openai-compatible", "deepseek-chat", 2, false),
                    new AiStreamChunk("与分代收集", AiUsage.actual(20, 10, 30), "openai-compatible", "deepseek-chat", 2, false)
            );
        });

        DefaultAiGateway gateway = new DefaultAiGateway(List.of(fallback, primary), registry, disabledBudgetGuard(cfg), ledger);
        List<AiStreamChunk> chunks = gateway.chatStream(sampleRequest()).collectList().block();

        assertNotNull(chunks);
        assertEquals(2, chunks.size());
        assertEquals("标记-清除与分代收集", chunks.get(0).text() + chunks.get(1).text());
        assertEquals(1, primaryCalls.get());
        assertEquals(1, fallbackCalls.get());

        ArgumentCaptor<AiUsageLedgerService.AttemptRecord> captor =
                ArgumentCaptor.forClass(AiUsageLedgerService.AttemptRecord.class);
        verify(ledger, times(2)).recordAttempt(captor.capture());
        List<AiUsageLedgerService.AttemptRecord> records = captor.getAllValues();
        assertEquals("dashscope", records.get(0).provider());
        assertEquals(1, records.get(0).attemptNo());
        assertEquals("FAILED", records.get(0).status());
        assertEquals("openai-compatible", records.get(1).provider());
        assertEquals(2, records.get(1).attemptNo());
        assertEquals("SUCCEEDED", records.get(1).status());
        assertEquals(30, records.get(1).usage().totalTokens());
    }

    @Test
    void primaryFailsAfterFirstToken_shouldThrowMidStreamExceptionWithoutFallback() {
        KnowsAiGatewayConfig cfg = gatewayConfig(5, 10, 50f);
        AiResilienceRegistry registry = new AiResilienceRegistry(cfg);
        AiUsageLedgerService ledger = mock(AiUsageLedgerService.class);

        AtomicInteger fallbackCalls = new AtomicInteger();
        AiProviderAdapter primary = new StubStreamProvider("dashscope", "qwen-max", req -> Flux.concat(
                Flux.just(new AiStreamChunk("已输出首段", null, "dashscope", "qwen-max", 1, false)),
                Flux.error(new RuntimeException("connection reset mid-stream"))
        ));
        AiProviderAdapter fallback = new StubStreamProvider("openai-compatible", "deepseek-chat", req -> {
            fallbackCalls.incrementAndGet();
            return Flux.just(new AiStreamChunk("不应混答", null, "openai-compatible", "deepseek-chat", 2, false));
        });

        DefaultAiGateway gateway = new DefaultAiGateway(List.of(primary, fallback), registry, disabledBudgetGuard(cfg), ledger);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        StringBuilder received = new StringBuilder();
        gateway.chatStream(sampleRequest()).subscribe(c -> received.append(c.text()), thrown::set);

        assertEquals("已输出首段", received.toString());
        assertInstanceOf(AiMidStreamException.class, thrown.get());
        assertEquals(0, fallbackCalls.get(), "首 token 后严禁切换备用供应商混答");

        ArgumentCaptor<AiUsageLedgerService.AttemptRecord> captor =
                ArgumentCaptor.forClass(AiUsageLedgerService.AttemptRecord.class);
        verify(ledger, times(1)).recordAttempt(captor.capture());
        assertEquals(AiGatewayException.CODE_MID_STREAM_FAILED, captor.getValue().errorCode());
    }

    @Test
    void userCancel_shouldDisposeUpstreamAndNotRecordCircuitBreakerFailure() {
        KnowsAiGatewayConfig cfg = gatewayConfig(2, 5, 50f);
        AiResilienceRegistry registry = new AiResilienceRegistry(cfg);
        AiUsageLedgerService ledger = mock(AiUsageLedgerService.class);

        AtomicBoolean upstreamCancelled = new AtomicBoolean(false);
        Sinks.Many<AiStreamChunk> sink = Sinks.many().unicast().onBackpressureBuffer();
        AiProviderAdapter primary = new StubStreamProvider("dashscope", "qwen-max", req ->
                sink.asFlux().doOnCancel(() -> upstreamCancelled.set(true)));

        DefaultAiGateway gateway = new DefaultAiGateway(List.of(primary), registry, disabledBudgetGuard(cfg), ledger);
        Disposable disposable = gateway.chatStream(sampleRequest()).subscribe();
        sink.tryEmitNext(new AiStreamChunk("部分内容", null, "dashscope", "qwen-max", 1, false));
        disposable.dispose();

        assertTrue(upstreamCancelled.get(), "取消订阅须即时中止上游流");
        CircuitBreaker cb = registry.circuitBreaker("dashscope", AiChatRequest.CAP_CHAT);
        assertEquals(CircuitBreaker.State.CLOSED, cb.getState());
        assertEquals(0, cb.getMetrics().getNumberOfFailedCalls(), "用户取消不得计入熔断失败率");

        ArgumentCaptor<AiUsageLedgerService.AttemptRecord> captor =
                ArgumentCaptor.forClass(AiUsageLedgerService.AttemptRecord.class);
        verify(ledger, times(1)).recordAttempt(captor.capture());
        assertEquals("CANCELLED", captor.getValue().status());
    }

    @Test
    void circuitBreakerOpen_shouldFastFailWithUpstreamUnavailable() {
        KnowsAiGatewayConfig cfg = gatewayConfig(2, 5, 50f);
        AiResilienceRegistry registry = new AiResilienceRegistry(cfg);
        AiUsageLedgerService ledger = mock(AiUsageLedgerService.class);

        AtomicInteger primaryCalls = new AtomicInteger();
        AiProviderAdapter primary = new StubStreamProvider("dashscope", "qwen-max", req -> {
            primaryCalls.incrementAndGet();
            return Flux.error(new RuntimeException("503 upstream down"));
        });

        DefaultAiGateway gateway = new DefaultAiGateway(List.of(primary), registry, disabledBudgetGuard(cfg), ledger);
        for (int i = 0; i < 2; i++) {
            assertThrows(AiGatewayException.class, () -> gateway.chatStream(sampleRequest()).collectList().block());
        }
        CircuitBreaker cb = registry.circuitBreaker("dashscope", AiChatRequest.CAP_CHAT);
        assertEquals(CircuitBreaker.State.OPEN, cb.getState());

        AiGatewayException fastFail = assertThrows(AiGatewayException.class,
                () -> gateway.chatStream(sampleRequest()).collectList().block());
        assertEquals(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, fastFail.getErrorCode());
        assertEquals(2, primaryCalls.get(), "熔断打开后应快速失败，不再穿透到上游");
    }

    private static final class StubStreamProvider implements AiProviderAdapter {
        private final String name;
        private final String model;
        private final java.util.function.Function<AiChatRequest, Flux<AiStreamChunk>> handler;

        private StubStreamProvider(String name, String model,
                                   java.util.function.Function<AiChatRequest, Flux<AiStreamChunk>> handler) {
            this.name = name;
            this.model = model;
            this.handler = handler;
        }

        @Override
        public String providerName() {
            return name;
        }

        @Override
        public boolean isAvailable(String capability) {
            return true;
        }

        @Override
        public String defaultModel(String capability) {
            return model;
        }

        @Override
        public Flux<AiStreamChunk> chatStream(AiChatRequest request, String model, int attemptNo) {
            return handler.apply(request);
        }

        @Override
        public com.ruoyi.knows.ai.gateway.AiChatResult chat(AiChatRequest request, String model, int attemptNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AiEmbedResult embed(AiEmbedRequest request, String model, int attemptNo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AiRerankResult rerank(AiRerankRequest request, String model) {
            return AiRerankResult.degraded(0L, "stub");
        }
    }
}
