package com.ruoyi.knows.queue;

import java.util.Date;

/**
 * 任务只读视图（TaskQueue 查询与提交的返回契约）。
 *
 * <p>时间字段沿用项目实体的 {@link Date} 口径，与 MyBatis 映射保持一致；
 * 任务真源为 MySQL {@code knows_task}，Redis 消息只携带 taskId 等信封字段。</p>
 */
public record TaskView(
        Long taskId,
        String taskKey,
        String taskType,
        TaskStream stream,
        String bizType,
        String bizId,
        Long userId,
        String payload,
        String traceId,
        TaskStatus status,
        int attemptCount,
        int maxAttempts,
        Date nextVisibleAt,
        String leaseOwner,
        Date leaseExpiresAt,
        String lastError,
        Date dlqAt,
        Date createTime,
        Date updateTime
) {

    /** 当前状态是否为终态 */
    public boolean isTerminal() {
        return status != null && status.isTerminal();
    }

    /** 当前状态是否允许取消 */
    public boolean canCancel() {
        return status != null && status.isCancellable();
    }
}
