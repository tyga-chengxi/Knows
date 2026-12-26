package com.ruoyi.knows.queue;

/**
 * M1 任务信封（Outbox payload JSON 与 Redis Stream 消息字段共用）。
 *
 * <p>只包含任务定位与追踪信息，禁止放简历正文、知识原文、Prompt 或密钥。</p>
 */
public record TaskEnvelope(
        Long taskId,
        String taskKey,
        String taskType,
        String traceId,
        int attemptNo
) {
}
