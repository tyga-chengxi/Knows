package com.ruoyi.knows.observability;

/**
 * M5 核心业务指标契约与指标名常量（低基数维度约束：严禁注入 userId / sessionId / turnId / taskId / ip 等高基数标签）。
 *
 * <p>Step 0 仅定义常量与默认 no-op 契约，供切片 J1（Micrometer 实现与插桩）与切片 J2（限流上报）零冲突并行开发。</p>
 */
public interface KnowsMetrics {

    // ---- AI Gateway 指标 ----
    String AI_REQUESTS_TOTAL = "knows.ai.requests";
    String AI_DURATION_SECONDS = "knows.ai.duration";
    String AI_TTFT_SECONDS = "knows.ai.ttft";
    String AI_FALLBACK_TOTAL = "knows.ai.fallback";
    String AI_TOKENS_TOTAL = "knows.ai.tokens";
    String AI_COST_MICROS_TOTAL = "knows.ai.cost.micros";
    String AI_CIRCUIT_STATE = "knows.ai.circuit.state";

    // ---- SSE / 回合指标 ----
    String SSE_ACTIVE_CONNECTIONS = "knows.sse.active.connections";
    String SSE_EVENTS_TOTAL = "knows.sse.events";

    // ---- 任务队列 / Outbox / DLQ 指标 ----
    String QUEUE_OUTBOX_PENDING = "knows.queue.outbox.pending";
    String QUEUE_STREAM_LENGTH = "knows.queue.stream.length";
    String QUEUE_STREAM_PENDING = "knows.queue.stream.pending";
    String QUEUE_TASKS_TOTAL = "knows.queue.tasks";

    // ---- RAG 检索与权限过滤指标 ----
    String RAG_RETRIEVE_DURATION_SECONDS = "knows.rag.retrieve.duration";
    String RAG_DEGRADED_TOTAL = "knows.rag.degraded";
    String RAG_VISIBILITY_FILTERED_TOTAL = "knows.rag.visibility.filtered";

    // ---- 分布式限流指标 ----
    String RATE_LIMIT_REQUESTS_TOTAL = "knows.ratelimit.requests";

    /** 无观测实现或纯逻辑单测使用的空实现 */
    KnowsMetrics NOOP = new KnowsMetrics() {
    };

    default void recordAiRequest(String provider, String model, String capability, String outcome, long durationMs) {
    }

    default void recordAiTtft(String provider, String model, long ttftMs) {
    }

    default void recordAiFallback(String capability, String fromProvider, String toProvider, String reason) {
    }

    default void recordAiUsage(String provider, String model, long promptTokens, long completionTokens, long costMicros) {
    }

    default void recordSseEvent(String action) {
    }

    default void recordQueueTask(String stream, String taskType, String outcome) {
    }

    default void recordRagRetrieve(boolean degraded, long durationMs) {
    }

    default void recordRagDegraded(String stage, String reason) {
    }

    default void recordRagVisibilityFiltered(String stage, int droppedCount) {
    }

    default void recordRateLimit(String rule, String dimension, String outcome) {
    }
}
