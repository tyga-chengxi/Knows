package com.ruoyi.knows.ai.gateway;

import org.springframework.ai.chat.prompt.Prompt;

/**
 * AI Gateway 对话请求契约（流式与同步共用）。
 */
public record AiChatRequest(
        String capability,
        Prompt prompt,
        Long userId,
        String sessionId,
        Long turnId,
        Long taskId,
        String traceId,
        Integer maxTokens,
        String preferredModel
) {

    public static final String CAP_CHAT = "chat";
    public static final String CAP_INTENT = "intent";
    public static final String CAP_SUMMARY = "summary";
    public static final String CAP_RESUME = "resume";
    public static final String CAP_WEEKLY = "weekly";

    public AiChatRequest {
        if (prompt == null) {
            throw new IllegalArgumentException("prompt 不能为空");
        }
        capability = (capability == null || capability.isBlank()) ? CAP_CHAT : capability.trim();
        traceId = traceId == null ? "" : traceId.trim();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String capability = CAP_CHAT;
        private Prompt prompt;
        private Long userId;
        private String sessionId;
        private Long turnId;
        private Long taskId;
        private String traceId;
        private Integer maxTokens;
        private String preferredModel;

        private Builder() {
        }

        public Builder capability(String capability) {
            this.capability = capability;
            return this;
        }

        public Builder prompt(Prompt prompt) {
            this.prompt = prompt;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder sessionId(String sessionId) {
            this.sessionId = sessionId;
            return this;
        }

        public Builder turnId(Long turnId) {
            this.turnId = turnId;
            return this;
        }

        public Builder taskId(Long taskId) {
            this.taskId = taskId;
            return this;
        }

        public Builder traceId(String traceId) {
            this.traceId = traceId;
            return this;
        }

        public Builder maxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder preferredModel(String preferredModel) {
            this.preferredModel = preferredModel;
            return this;
        }

        public AiChatRequest build() {
            return new AiChatRequest(capability, prompt, userId, sessionId, turnId,
                    taskId, traceId, maxTokens, preferredModel);
        }
    }
}
