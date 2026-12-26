package com.ruoyi.knows.queue;

/**
 * 任务处理器契约。
 *
 * <p>实现只能依据 {@link TaskContext} 中的 taskId/bizId/userId/payload 重新查库，
 * 严禁依赖提交线程的 SecurityUtils/ThreadLocal；重复投递必须幂等。</p>
 */
public interface TaskHandler {

    /** 处理器负责的任务类型（与 {@link TaskTypes} 对齐） */
    String taskType();

    /** 执行业务；可重试异常抛 {@link TaskRetryableException}，永久失败抛 {@link TaskPermanentException} */
    void handle(TaskContext ctx) throws Exception;

    /**
     * 任务进入终态失败（DLQ）时的业务补偿回调（可选），如把简历分析置为失败。
     * 默认空实现。
     */
    default void onTerminalFailure(TaskContext ctx, Throwable error) {
    }
}
