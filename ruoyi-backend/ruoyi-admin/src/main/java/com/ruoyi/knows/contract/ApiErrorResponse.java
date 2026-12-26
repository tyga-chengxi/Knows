package com.ruoyi.knows.contract;

/**
 * M3 统一错误信封（与 contracts/generated/openapi.yaml ApiErrorResponse 及前端 validators 对齐）。
 *
 * <p>配合语义 HTTP 状态码（400/401/403/404/409/429/500/502/503/504）返回，
 * 杜绝 HTTP 200 夹带错误 JSON 导致流式与轮询客户端卡死。</p>
 */
public record ApiErrorResponse(
        String code,
        String message,
        Object data,
        String traceId
) {

    public ApiErrorResponse {
        code = (code == null || code.isBlank()) ? KnowsErrorCode.INTERNAL_ERROR.code() : code.trim();
        message = (message == null || message.isBlank())
                ? KnowsErrorCode.fromCode(code).userMessage() : message;
        traceId = traceId == null ? "" : traceId;
    }

    public static ApiErrorResponse of(KnowsErrorCode errorCode, String overrideMessage,
                                      Object data, String traceId) {
        KnowsErrorCode effective = errorCode == null ? KnowsErrorCode.INTERNAL_ERROR : errorCode;
        String msg = (overrideMessage == null || overrideMessage.isBlank())
                ? effective.userMessage() : overrideMessage;
        return new ApiErrorResponse(effective.code(), msg, data, traceId);
    }

    public static ApiErrorResponse of(KnowsErrorCode errorCode, String traceId) {
        return of(errorCode, null, null, traceId);
    }
}
