package com.ruoyi.knows.queue;

import java.io.Serializable;
import java.util.function.BooleanSupplier;

/**
 * 任务执行上下文（由消费者在领取租约后构造并传入 Handler）。
 *
 * <p>只携带任务身份/载荷/尝试信息，不携带任何 SecurityContext；
 * {@link #isCancelled()} 可由消费者注入实时查库钩子，默认恒为 false。</p>
 */
public final class TaskContext implements Serializable {

    private static final long serialVersionUID = 1L;

    private final Long taskId;
    private final String taskKey;
    private final String taskType;
    private final TaskStream stream;
    private final String bizType;
    private final String bizId;
    private final Long userId;
    private final String payload;
    private final String traceId;
    private final int attemptCount;
    private final int maxAttempts;
    private final String workerId;
    private final transient BooleanSupplier cancellationCheck;

    private TaskContext(Builder builder) {
        this.taskId = builder.taskId;
        this.taskKey = builder.taskKey;
        this.taskType = builder.taskType;
        this.stream = builder.stream;
        this.bizType = builder.bizType;
        this.bizId = builder.bizId;
        this.userId = builder.userId;
        this.payload = builder.payload;
        this.traceId = builder.traceId;
        this.attemptCount = builder.attemptCount;
        this.maxAttempts = builder.maxAttempts;
        this.workerId = builder.workerId;
        this.cancellationCheck = builder.cancellationCheck;
    }

    public Long taskId() {
        return taskId;
    }

    public String taskKey() {
        return taskKey;
    }

    public String taskType() {
        return taskType;
    }

    public TaskStream stream() {
        return stream;
    }

    public String bizType() {
        return bizType;
    }

    public String bizId() {
        return bizId;
    }

    public Long userId() {
        return userId;
    }

    public String payload() {
        return payload;
    }

    public String traceId() {
        return traceId;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public String workerId() {
        return workerId;
    }

    /** 任务是否已被取消（协作式检查，运行中任务不强制中断） */
    public boolean isCancelled() {
        return cancellationCheck != null && cancellationCheck.getAsBoolean();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Long taskId;
        private String taskKey;
        private String taskType;
        private TaskStream stream;
        private String bizType;
        private String bizId;
        private Long userId;
        private String payload;
        private String traceId;
        private int attemptCount;
        private int maxAttempts;
        private String workerId;
        private BooleanSupplier cancellationCheck;

        private Builder() {
        }

        public Builder taskId(Long taskId) {
            this.taskId = taskId;
            return this;
        }

        public Builder taskKey(String taskKey) {
            this.taskKey = taskKey;
            return this;
        }

        public Builder taskType(String taskType) {
            this.taskType = taskType;
            return this;
        }

        public Builder stream(TaskStream stream) {
            this.stream = stream;
            return this;
        }

        public Builder bizType(String bizType) {
            this.bizType = bizType;
            return this;
        }

        public Builder bizId(String bizId) {
            this.bizId = bizId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder payload(String payload) {
            this.payload = payload;
            return this;
        }

        public Builder traceId(String traceId) {
            this.traceId = traceId;
            return this;
        }

        public Builder attemptCount(int attemptCount) {
            this.attemptCount = attemptCount;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder workerId(String workerId) {
            this.workerId = workerId;
            return this;
        }

        public Builder cancellationCheck(BooleanSupplier cancellationCheck) {
            this.cancellationCheck = cancellationCheck;
            return this;
        }

        public TaskContext build() {
            return new TaskContext(this);
        }
    }
}
