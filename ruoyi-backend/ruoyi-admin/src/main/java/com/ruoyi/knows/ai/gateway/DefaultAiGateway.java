package com.ruoyi.knows.ai.gateway;

import com.ruoyi.knows.ai.budget.AiPlatformBudgetGuard;
import com.ruoyi.knows.ai.budget.AiUsageLedgerService;
import com.ruoyi.knows.observability.KnowsMetrics;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * M2 统一 AI Gateway 默认实现：
 * - 多供应商候选路由（DashScope 主 + OpenAI 兼容备）；
 * - Resilience4j 按 {@code provider:capability} 熔断与信号量并发槽隔离；
 * - 流式调用：首 token 前失败自动切换下一候选重试，首 token 后失败抛 {@link AiMidStreamException} 绝不混答；
 * - 取消操作中止上游且不计入熔断失败；每次物理尝试落入 {@code knows_ai_usage_ledger}。
 */
@Primary
@Service
public class DefaultAiGateway implements AiGateway {

    private static final Logger log = LoggerFactory.getLogger(DefaultAiGateway.class);

    private final List<AiProviderAdapter> adapters;
    private final AiResilienceRegistry resilienceRegistry;
    private final AiPlatformBudgetGuard budgetGuard;
    private final AiUsageLedgerService ledgerService;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public DefaultAiGateway(List<AiProviderAdapter> adapters,
                            AiResilienceRegistry resilienceRegistry,
                            AiPlatformBudgetGuard budgetGuard,
                            AiUsageLedgerService ledgerService) {
        this.adapters = adapters == null ? List.of() : orderAdapters(adapters);
        this.resilienceRegistry = resilienceRegistry;
        this.budgetGuard = budgetGuard;
        this.ledgerService = ledgerService;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    @Override
    public Flux<AiStreamChunk> chatStream(AiChatRequest request) {
        return Flux.defer(() -> {
            AiPlatformBudgetGuard.Permit userPermit = budgetGuard.checkAndAcquire(request.userId());
            List<AiProviderAdapter> candidates = availableCandidates(request.capability());
            if (candidates.isEmpty()) {
                userPermit.close();
                return Flux.error(new AiGatewayException(
                        AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "无可用 AI 供应商", true, 503));
            }
            return executeStreamCandidate(request, candidates, 0, userPermit)
                    .doFinally(signal -> userPermit.close());
        });
    }

    private Flux<AiStreamChunk> executeStreamCandidate(AiChatRequest request,
                                                       List<AiProviderAdapter> candidates,
                                                       int index,
                                                       AiPlatformBudgetGuard.Permit userPermit) {
        AiProviderAdapter adapter = candidates.get(index);
        String provider = adapter.providerName();
        String model = resolveModel(request.preferredModel(), adapter, request.capability());
        int attemptNo = index + 1;
        CircuitBreaker cb = resilienceRegistry.circuitBreaker(provider, request.capability());
        Bulkhead bulkhead = resilienceRegistry.bulkhead(provider, request.capability());

        if (!cb.tryAcquirePermission()) {
            recordFailure(request, provider, model, attemptNo, 0L, AiGatewayException.CODE_UPSTREAM_UNAVAILABLE);
            if (index + 1 < candidates.size()) {
                log.warn("主供应商熔断打开，切换备用供应商: capability={} from={}", request.capability(), provider);
                metrics.recordAiFallback(request.capability(), provider, candidates.get(index + 1).providerName(), "circuit_open");
                return executeStreamCandidate(request, candidates, index + 1, userPermit);
            }
            return Flux.error(new AiGatewayException(
                    AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "AI 通道熔断中，请稍后重试", true, 503));
        }
        if (!bulkhead.tryAcquirePermission()) {
            cb.releasePermission();
            recordFailure(request, provider, model, attemptNo, 0L, AiGatewayException.CODE_CONCURRENCY_LIMITED);
            if (index + 1 < candidates.size()) {
                metrics.recordAiFallback(request.capability(), provider, candidates.get(index + 1).providerName(), "bulkhead_full");
                return executeStreamCandidate(request, candidates, index + 1, userPermit);
            }
            return Flux.error(new AiGatewayException(
                    AiGatewayException.CODE_CONCURRENCY_LIMITED, "AI 通道并发已满，请稍后重试", true, 429));
        }

        long startMs = System.currentTimeMillis();
        long startNano = System.nanoTime();
        AtomicBoolean firstTokenEmitted = new AtomicBoolean(false);
        AtomicBoolean settled = new AtomicBoolean(false);
        AtomicReference<Long> ttftMs = new AtomicReference<>(null);
        AtomicReference<AiUsage> latestUsage = new AtomicReference<>(null);
        StringBuilder emittedText = new StringBuilder();

        return adapter.chatStream(request, model, attemptNo)
                .doOnNext(chunk -> {
                    if (chunk.text() != null && !chunk.text().isEmpty()) {
                        if (firstTokenEmitted.compareAndSet(false, true)) {
                            long ttft = System.currentTimeMillis() - startMs;
                            ttftMs.set(ttft);
                            metrics.recordAiTtft(provider, model, ttft);
                        }
                        emittedText.append(chunk.text());
                    }
                    if (chunk.usage() != null) {
                        latestUsage.set(chunk.usage());
                    }
                })
                .doOnComplete(() -> {
                    if (settled.compareAndSet(false, true)) {
                        long durationNano = System.nanoTime() - startNano;
                        cb.onSuccess(durationNano, TimeUnit.NANOSECONDS);
                        bulkhead.onComplete();
                        AiUsage usage = latestUsage.get();
                        if (usage == null) {
                            usage = AiUsage.estimated(
                                    TokenEstimator.estimatePrompt(request.prompt()),
                                    TokenEstimator.estimateText(emittedText.toString()));
                        }
                        long elapsedMs = System.currentTimeMillis() - startMs;
                        metrics.recordAiRequest(provider, model, request.capability(), "succeeded", elapsedMs);
                        ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                                request.turnId(), request.taskId(), request.sessionId(), request.userId(),
                                request.capability(), provider, model, attemptNo, usage,
                                elapsedMs, ttftMs.get(),
                                "SUCCEEDED", "", request.traceId()));
                    }
                })
                .doOnCancel(() -> {
                    if (settled.compareAndSet(false, true)) {
                        // 主动取消不计入熔断失败率，直接释放许可
                        cb.releasePermission();
                        bulkhead.onComplete();
                        long elapsedMs = System.currentTimeMillis() - startMs;
                        metrics.recordAiRequest(provider, model, request.capability(), "cancelled", elapsedMs);
                        AiUsage usage = firstTokenEmitted.get()
                                ? AiUsage.estimated(TokenEstimator.estimatePrompt(request.prompt()),
                                        TokenEstimator.estimateText(emittedText.toString()))
                                : AiUsage.empty();
                        ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                                request.turnId(), request.taskId(), request.sessionId(), request.userId(),
                                request.capability(), provider, model, attemptNo, usage,
                                elapsedMs, ttftMs.get(),
                                "CANCELLED", "", request.traceId()));
                    }
                })
                .onErrorResume(error -> {
                    if (settled.compareAndSet(false, true)) {
                        long durationNano = System.nanoTime() - startNano;
                        cb.onError(durationNano, TimeUnit.NANOSECONDS, error);
                        bulkhead.onComplete();
                        long elapsedMs = System.currentTimeMillis() - startMs;
                        String errCode = firstTokenEmitted.get()
                                ? AiGatewayException.CODE_MID_STREAM_FAILED : errorCodeOf(error);
                        metrics.recordAiRequest(provider, model, request.capability(), "failed", elapsedMs);
                        AiUsage usage = firstTokenEmitted.get()
                                ? AiUsage.estimated(TokenEstimator.estimatePrompt(request.prompt()),
                                        TokenEstimator.estimateText(emittedText.toString()))
                                : AiUsage.empty();
                        ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                                request.turnId(), request.taskId(), request.sessionId(), request.userId(),
                                request.capability(), provider, model, attemptNo, usage,
                                elapsedMs, ttftMs.get(),
                                "FAILED", errCode, request.traceId()));
                    }
                    if (firstTokenEmitted.get()) {
                        // 首 token 之后严禁切备用模型混答
                        return Flux.error(new AiMidStreamException(
                                "流式生成中途中断，请重试: " + safeMessage(error),
                                provider, model, emittedText.length(), error));
                    }
                    if (index + 1 < candidates.size()) {
                        log.warn("首 token 前主供应商失败，自动降级备用: capability={} from={} err={}",
                                request.capability(), provider, safeMessage(error));
                        metrics.recordAiFallback(request.capability(), provider, candidates.get(index + 1).providerName(), errorCodeOf(error));
                        return executeStreamCandidate(request, candidates, index + 1, userPermit);
                    }
                    return Flux.error(wrapGatewayException(error));
                });
    }

    @Override
    public AiChatResult chat(AiChatRequest request) {
        try (AiPlatformBudgetGuard.Permit ignored = budgetGuard.checkAndAcquire(request.userId())) {
            List<AiProviderAdapter> candidates = availableCandidates(request.capability());
            if (candidates.isEmpty()) {
                throw new AiGatewayException(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "无可用 AI 供应商", true, 503);
            }
            RuntimeException lastError = null;
            for (int i = 0; i < candidates.size(); i++) {
                AiProviderAdapter adapter = candidates.get(i);
                String provider = adapter.providerName();
                String model = resolveModel(request.preferredModel(), adapter, request.capability());
                int attemptNo = i + 1;
                long start = System.currentTimeMillis();
                try {
                    AiChatResult result = executeProtected(provider, request.capability(),
                            () -> adapter.chat(request, model, attemptNo));
                    metrics.recordAiRequest(provider, model, request.capability(), "succeeded", result.latencyMs());
                    ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                            request.turnId(), request.taskId(), request.sessionId(), request.userId(),
                            request.capability(), provider, model, attemptNo, result.usage(),
                            result.latencyMs(), null, "SUCCEEDED", "", request.traceId()));
                    return result;
                } catch (RuntimeException e) {
                    lastError = e;
                    recordFailure(request, provider, model, attemptNo,
                            System.currentTimeMillis() - start, errorCodeOf(e));
                    if (i + 1 < candidates.size()) {
                        log.warn("同步调用主供应商失败，降级备用: capability={} from={} err={}",
                                request.capability(), provider, safeMessage(e));
                        metrics.recordAiFallback(request.capability(), provider, candidates.get(i + 1).providerName(), errorCodeOf(e));
                    }
                }
            }
            throw wrapGatewayException(lastError);
        }
    }

    @Override
    public AiEmbedResult embed(AiEmbedRequest request) {
        try (AiPlatformBudgetGuard.Permit ignored = budgetGuard.checkAndAcquire(request.userId())) {
            List<AiProviderAdapter> candidates = availableCandidates(AiEmbedRequest.CAP_EMBED);
            if (candidates.isEmpty()) {
                throw new AiGatewayException(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "无可用向量化供应商", true, 503);
            }
            RuntimeException lastError = null;
            for (int i = 0; i < candidates.size(); i++) {
                AiProviderAdapter adapter = candidates.get(i);
                String provider = adapter.providerName();
                String model = resolveModel(request.preferredModel(), adapter, AiEmbedRequest.CAP_EMBED);
                int attemptNo = i + 1;
                long start = System.currentTimeMillis();
                try {
                    AiEmbedResult result = executeProtected(provider, AiEmbedRequest.CAP_EMBED,
                            () -> adapter.embed(request, model, attemptNo));
                    ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                            null, request.taskId(), "", request.userId(),
                            AiEmbedRequest.CAP_EMBED, provider, model, attemptNo, result.usage(),
                            result.latencyMs(), null, "SUCCEEDED", "", request.traceId()));
                    return result;
                } catch (RuntimeException e) {
                    lastError = e;
                    ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                            null, request.taskId(), "", request.userId(),
                            AiEmbedRequest.CAP_EMBED, provider, model, attemptNo, AiUsage.empty(),
                            System.currentTimeMillis() - start, null, "FAILED", errorCodeOf(e), request.traceId()));
                }
            }
            throw wrapGatewayException(lastError);
        }
    }

    @Override
    public AiRerankResult rerank(AiRerankRequest request) {
        List<AiProviderAdapter> candidates = availableCandidates(AiRerankRequest.CAP_RERANK);
        if (candidates.isEmpty()) {
            return AiRerankResult.degraded(0L, "reranker_unavailable");
        }
        AiProviderAdapter adapter = candidates.get(0);
        String provider = adapter.providerName();
        String model = adapter.defaultModel(AiRerankRequest.CAP_RERANK);
        long start = System.currentTimeMillis();
        try {
            AiRerankResult result = executeProtected(provider, AiRerankRequest.CAP_RERANK,
                    () -> adapter.rerank(request, model));
            ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                    null, null, request.sessionId(), request.userId(),
                    AiRerankRequest.CAP_RERANK, provider, model, 1,
                    AiUsage.estimated(TokenEstimator.estimateText(request.query()), 0),
                    result.latencyMs(), null, result.degraded() ? "DEGRADED" : "SUCCEEDED",
                    result.degradeReason(), request.traceId()));
            return result;
        } catch (RuntimeException e) {
            long elapsed = System.currentTimeMillis() - start;
            ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                    null, null, request.sessionId(), request.userId(),
                    AiRerankRequest.CAP_RERANK, provider, model, 1, AiUsage.empty(),
                    elapsed, null, "DEGRADED", errorCodeOf(e), request.traceId()));
            return AiRerankResult.degraded(elapsed, errorCodeOf(e));
        }
    }

    private <T> T executeProtected(String provider, String capability, java.util.function.Supplier<T> action) {
        CircuitBreaker cb = resilienceRegistry.circuitBreaker(provider, capability);
        Bulkhead bulkhead = resilienceRegistry.bulkhead(provider, capability);
        return Bulkhead.decorateSupplier(bulkhead, CircuitBreaker.decorateSupplier(cb, action)).get();
    }

    private List<AiProviderAdapter> availableCandidates(String capability) {
        List<AiProviderAdapter> list = new ArrayList<>();
        for (AiProviderAdapter adapter : adapters) {
            if (adapter != null && adapter.isAvailable(capability)) {
                list.add(adapter);
            }
        }
        return list;
    }

    private void recordFailure(AiChatRequest request, String provider, String model,
                               int attemptNo, long latencyMs, String errorCode) {
        metrics.recordAiRequest(provider, model, request.capability(), "failed", latencyMs);
        ledgerService.recordAttempt(new AiUsageLedgerService.AttemptRecord(
                request.turnId(), request.taskId(), request.sessionId(), request.userId(),
                request.capability(), provider, model, attemptNo, AiUsage.empty(),
                latencyMs, null, "FAILED", errorCode, request.traceId()));
    }

    private static List<AiProviderAdapter> orderAdapters(List<AiProviderAdapter> raw) {
        List<AiProviderAdapter> ordered = new ArrayList<>(raw.size());
        for (AiProviderAdapter a : raw) {
            if (DashScopeAiProvider.PROVIDER.equalsIgnoreCase(a.providerName())) {
                ordered.add(a);
            }
        }
        for (AiProviderAdapter a : raw) {
            if (!DashScopeAiProvider.PROVIDER.equalsIgnoreCase(a.providerName())) {
                ordered.add(a);
            }
        }
        return ordered;
    }

    private static String resolveModel(String preferred, AiProviderAdapter adapter, String capability) {
        return preferred != null && !preferred.isBlank() ? preferred.trim() : adapter.defaultModel(capability);
    }

    private static String errorCodeOf(Throwable e) {
        if (e instanceof AiGatewayException ge) {
            return ge.getErrorCode();
        }
        if (e instanceof CallNotPermittedException) {
            return AiGatewayException.CODE_UPSTREAM_UNAVAILABLE;
        }
        if (e instanceof BulkheadFullException) {
            return AiGatewayException.CODE_CONCURRENCY_LIMITED;
        }
        return AiGatewayException.CODE_UPSTREAM_ERROR;
    }

    private static AiGatewayException wrapGatewayException(Throwable e) {
        if (e instanceof AiGatewayException ge) {
            return ge;
        }
        if (e instanceof CallNotPermittedException) {
            return new AiGatewayException(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE,
                    "AI 通道熔断中，请稍后重试", true, 503, e);
        }
        if (e instanceof BulkheadFullException) {
            return new AiGatewayException(AiGatewayException.CODE_CONCURRENCY_LIMITED,
                    "AI 通道并发已满，请稍后重试", true, 429, e);
        }
        return new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR,
                "AI 调用失败: " + safeMessage(e), true, 502, e);
    }

    private static String safeMessage(Throwable e) {
        return e == null || e.getMessage() == null ? "unknown" : e.getMessage();
    }
}
