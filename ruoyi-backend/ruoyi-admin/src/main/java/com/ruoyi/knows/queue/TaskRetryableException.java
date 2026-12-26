package com.ruoyi.knows.queue;

/**
 * 可重试任务异常：消费者按退避策略转入 RETRY_WAIT，
 * 达到 maxAttempts 后转 FAILED（DLQ）并回调业务终态处理。
 */
public class TaskRetryableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TaskRetryableException(String message) {
        super(message);
    }

    public TaskRetryableException(String message, Throwable cause) {
        super(message, cause);
    }
}
