package com.ruoyi.knows.contract;

import com.ruoyi.knows.ai.gateway.AiBudgetExceededException;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.ai.gateway.AiMidStreamException;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.ratelimit.KnowsRateLimitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * M3 Knows 契约异常处理器：高优先级拦截 Knows 契约/AI 网关异常，返回语义 HTTP 状态与 {@link ApiErrorResponse}。
 *
 * <p>不修改若依原生 {@code GlobalExceptionHandler}，且不抢占存量 {@code ServiceException}/
 * {@code AccessDeniedException}，保障既有管理后台与 25 个 L2/L3 隔离测试零回归。</p>
 */
@RestControllerAdvice(basePackages = "com.ruoyi.knows")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class KnowsContractExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(KnowsContractExceptionHandler.class);

    @ExceptionHandler(KnowsBizException.class)
    public ResponseEntity<ApiErrorResponse> handleKnowsBiz(KnowsBizException ex) {
        KnowsErrorCode code = ex.getErrorCode();
        String traceId = currentTraceId();
        if (code.alert()) {
            log.warn("[Contract] code={} status={} traceId={} msg={}",
                    code.code(), code.httpStatus(), traceId, ex.getMessage());
        } else {
            log.debug("[Contract] code={} status={} traceId={} msg={}",
                    code.code(), code.httpStatus(), traceId, ex.getMessage());
        }
        return buildResponse(code.httpStatus(),
                ApiErrorResponse.of(code, ex.getMessage(), ex.getDetails(), traceId));
    }

    @ExceptionHandler(AiBudgetExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleBudgetExceeded(AiBudgetExceededException ex) {
        String traceId = currentTraceId();
        log.warn("[Contract] AI budget exceeded window={} used={}/{} traceId={}",
                ex.getWindow(), ex.getUsedMicros(), ex.getLimitMicros(), traceId);
        Map<String, Object> data = Map.of(
                "window", ex.getWindow() == null ? "" : ex.getWindow(),
                "retryable", true
        );
        return buildResponse(KnowsErrorCode.AI_BUDGET_EXCEEDED.httpStatus(),
                ApiErrorResponse.of(KnowsErrorCode.AI_BUDGET_EXCEEDED, null, data, traceId));
    }

    @ExceptionHandler(AiMidStreamException.class)
    public ResponseEntity<ApiErrorResponse> handleMidStream(AiMidStreamException ex) {
        String traceId = currentTraceId();
        log.warn("[Contract] AI mid-stream interrupted provider={} model={} emittedChars={} traceId={}",
                ex.getProvider(), ex.getModel(), ex.getEmittedChars(), traceId);
        Map<String, Object> data = Map.of(
                "emittedChars", ex.getEmittedChars(),
                "retryable", true
        );
        return buildResponse(KnowsErrorCode.AI_MID_STREAM_FAILED.httpStatus(),
                ApiErrorResponse.of(KnowsErrorCode.AI_MID_STREAM_FAILED, null, data, traceId));
    }

    @ExceptionHandler(AiGatewayException.class)
    public ResponseEntity<ApiErrorResponse> handleAiGateway(AiGatewayException ex) {
        KnowsErrorCode mapped = KnowsErrorCode.fromCode(ex.getErrorCode());
        int status = ex.getHttpStatus() >= 400 && ex.getHttpStatus() < 600
                ? ex.getHttpStatus() : mapped.httpStatus();
        String traceId = currentTraceId();
        log.warn("[Contract] AI gateway error code={} status={} traceId={} msg={}",
                mapped.code(), status, traceId, ex.getMessage());
        Map<String, Object> data = Map.of("retryable", ex.isRetryable());
        return buildResponse(status, ApiErrorResponse.of(mapped, mapped.userMessage(), data, traceId));
    }

    @ExceptionHandler(KnowsRateLimitException.class)
    public ResponseEntity<ApiErrorResponse> handleRateLimit(KnowsRateLimitException ex) {
        String traceId = currentTraceId();
        log.warn("[Contract] rate limit exceeded rule={} dim={} current={}/{} retryAfter={}s traceId={}",
                ex.getRule(), ex.getDimension(), ex.getCurrent(), ex.getLimit(), ex.getRetryAfterSeconds(), traceId);
        Map<String, Object> data = Map.of(
                "rule", ex.getRule() == null ? "" : ex.getRule(),
                "dimension", ex.getDimension() == null ? "" : ex.getDimension(),
                "retryAfterSeconds", ex.getRetryAfterSeconds(),
                "retryable", true
        );
        return ResponseEntity.status(KnowsErrorCode.RATE_LIMITED.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(ApiErrorResponse.of(KnowsErrorCode.RATE_LIMITED, null, data, traceId));
    }

    private static ResponseEntity<ApiErrorResponse> buildResponse(int status, ApiErrorResponse body) {
        int safeStatus = status >= 200 && status <= 599 ? status : 500;
        return ResponseEntity.status(safeStatus)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static String currentTraceId() {
        String id = TraceIds.current();
        return id == null ? "" : id;
    }
}
