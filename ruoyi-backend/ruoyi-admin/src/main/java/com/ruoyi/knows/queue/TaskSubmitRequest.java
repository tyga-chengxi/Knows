package com.ruoyi.knows.queue;

/**
 * 任务提交请求（幂等键驱动）。
 *
 * <p>约束：payload 只允许放 ID 与必要业务键（JSON 字符串），
 * 禁止放简历正文、知识原文、Prompt、Key 或口令；traceId 缺失时取当前 MDC 或生成。</p>
 */
public record TaskSubmitRequest(
        String taskKey,
        String taskType,
        TaskStream stream,
        String bizType,
        String bizId,
        Long userId,
        String payload,
        String traceId,
        int maxAttempts
) {

    public TaskSubmitRequest {
        taskKey = requireText(taskKey, "taskKey");
        taskType = requireText(taskType, "taskType");
        if (stream == null) {
            stream = TaskTypes.defaultStream(taskType);
        }
        bizType = bizType == null ? "" : bizType;
        bizId = bizId == null ? "" : bizId;
        payload = payload == null || payload.isBlank() ? "{}" : payload;
        String normalizedTrace = com.ruoyi.knows.common.logging.TraceIds.normalize(traceId);
        if (normalizedTrace == null) {
            normalizedTrace = com.ruoyi.knows.common.logging.TraceIds.normalize(
                    com.ruoyi.knows.common.logging.TraceIds.current());
        }
        traceId = normalizedTrace != null ? normalizedTrace
                : com.ruoyi.knows.common.logging.TraceIds.generate();
        if (maxAttempts <= 0) {
            maxAttempts = TaskTypes.defaultMaxAttempts(taskType);
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        return value.trim();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 便于业务发布者链式组装请求 */
    public static final class Builder {
        private String taskKey;
        private String taskType;
        private TaskStream stream;
        private String bizType;
        private String bizId;
        private Long userId;
        private String payload;
        private String traceId;
        private int maxAttempts;

        private Builder() {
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

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public TaskSubmitRequest build() {
            return new TaskSubmitRequest(taskKey, taskType, stream, bizType, bizId,
                    userId, payload, traceId, maxAttempts);
        }
    }
}
