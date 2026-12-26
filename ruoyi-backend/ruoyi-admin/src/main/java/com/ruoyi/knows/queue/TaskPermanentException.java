package com.ruoyi.knows.queue;

/**
 * 永久失败任务异常：无论剩余尝试次数多少均立即转 FAILED（DLQ），
 * 并回调业务终态处理（如简历分析置失败）。
 */
public class TaskPermanentException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TaskPermanentException(String message) {
        super(message);
    }

    public TaskPermanentException(String message, Throwable cause) {
        super(message, cause);
    }
}
