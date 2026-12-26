package com.ruoyi.knows.queue;

/**
 * M1 幂等任务状态。
 *
 * <p>状态流转约束：仅 {@link #QUEUED}/{@link #RETRY_WAIT} 可取消或重投；
 * {@link #SUCCEEDED}/{@link #FAILED}/{@link #CANCELLED} 为终态，终态不可再流转。
 * 业务与队列写入均以 CAS 条件更新保证同一状态只被一个 worker 领取。</p>
 */
public enum TaskStatus {

    /** 已入队，等待 worker 领取租约 */
    QUEUED,
    /** 已被 worker 持有租约执行中 */
    RUNNING,
    /** 可重试失败，等待 nextVisibleAt 到期后重投 */
    RETRY_WAIT,
    /** 执行成功（终态） */
    SUCCEEDED,
    /** 重试耗尽或永久失败进入 DLQ（终态） */
    FAILED,
    /** 已取消（终态） */
    CANCELLED;

    /** 是否为终态（终态不可再流转） */
    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }

    /** 是否允许取消（仅 QUEUED / RETRY_WAIT） */
    public boolean isCancellable() {
        return this == QUEUED || this == RETRY_WAIT;
    }

    /** 解析数据库/消息中的状态字符串；空白或未知值抛 IllegalArgumentException */
    public static TaskStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("任务状态不能为空");
        }
        try {
            return TaskStatus.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("未知任务状态: " + raw);
        }
    }
}
