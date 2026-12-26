package com.ruoyi.knows.contract;

/**
 * Knows 统一契约业务异常：强制绑定 {@link KnowsErrorCode}（源自 contracts/errors.yaml），
 * 由 {@link KnowsContractExceptionHandler} 映射为语义 HTTP 状态与 {@link ApiErrorResponse}。
 */
public class KnowsBizException extends RuntimeException {

    private final KnowsErrorCode errorCode;
    private final Object details;

    public KnowsBizException(KnowsErrorCode errorCode) {
        this(errorCode, errorCode == null ? KnowsErrorCode.INTERNAL_ERROR.userMessage() : errorCode.userMessage(), null);
    }

    public KnowsBizException(KnowsErrorCode errorCode, String message) {
        this(errorCode, message, null);
    }

    public KnowsBizException(KnowsErrorCode errorCode, String message, Object details) {
        super((message == null || message.isBlank())
                ? (errorCode == null ? KnowsErrorCode.INTERNAL_ERROR.userMessage() : errorCode.userMessage())
                : message);
        this.errorCode = errorCode == null ? KnowsErrorCode.INTERNAL_ERROR : errorCode;
        this.details = details;
    }

    public KnowsBizException(KnowsErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode == null ? KnowsErrorCode.INTERNAL_ERROR : errorCode;
        this.details = null;
    }

    public KnowsErrorCode getErrorCode() {
        return errorCode;
    }

    public int getHttpStatus() {
        return errorCode.httpStatus();
    }

    public Object getDetails() {
        return details;
    }
}
