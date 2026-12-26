package com.ruoyi.knows.ai.gateway;

/**
 * AI Gateway 统一异常基类：携带稳定字符串错误码、是否可重试与语义 HTTP 状态码。
 */
public class AiGatewayException extends RuntimeException {

    public static final String CODE_UPSTREAM_UNAVAILABLE = "AI_UPSTREAM_UNAVAILABLE";
    public static final String CODE_UPSTREAM_ERROR = "AI_UPSTREAM_ERROR";
    public static final String CODE_TIMEOUT = "AI_UPSTREAM_TIMEOUT";
    public static final String CODE_CONCURRENCY_LIMITED = "AI_CONCURRENCY_LIMITED";
    public static final String CODE_MID_STREAM_FAILED = "AI_MID_STREAM_FAILED";
    public static final String CODE_BUDGET_EXCEEDED = "AI_BUDGET_EXCEEDED";

    private final String errorCode;
    private final boolean retryable;
    private final int httpStatus;

    public AiGatewayException(String errorCode, String message, boolean retryable, int httpStatus) {
        super(message);
        this.errorCode = errorCode == null || errorCode.isBlank() ? CODE_UPSTREAM_ERROR : errorCode;
        this.retryable = retryable;
        this.httpStatus = httpStatus;
    }

    public AiGatewayException(String errorCode, String message, boolean retryable, int httpStatus, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode == null || errorCode.isBlank() ? CODE_UPSTREAM_ERROR : errorCode;
        this.retryable = retryable;
        this.httpStatus = httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
