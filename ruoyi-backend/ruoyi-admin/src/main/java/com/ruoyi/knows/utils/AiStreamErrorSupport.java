package com.ruoyi.knows.utils;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.knows.common.logging.LogMasker;
import com.ruoyi.knows.common.logging.TraceIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.HashMap;
import java.util.Map;

/**
 * AI 流式调用错误的安全降级：
 *   1) DashScope 原始错误体只截断、脱敏后写入 knows-ai 专用日志；
 *   2) 下发给前端的错误消息不再透传原始响应体（解析失败仅保留状态行描述）；
 *   3) SSE error payload 增量携带当前 traceId，便于用户报错时反查日志。
 */
public final class AiStreamErrorSupport {

    private static final Logger AI_LOG = LoggerFactory.getLogger("knows-ai");
    private static final int LOG_BODY_MAX_CHARS = 500;
    private static final int DETAIL_MAX_CHARS = 200;

    private AiStreamErrorSupport() {
    }

    /** 记录错误并返回可下发给前端的简短原因（不含原始响应体） */
    public static String describe(Throwable error) {
        if (error instanceof WebClientResponseException wce) {
            String body = wce.getResponseBodyAsString();
            AI_LOG.error("DashScope 流式调用失败 status={} body={} traceId={}",
                    wce.getStatusCode().value(),
                    LogMasker.mask(truncate(body, LOG_BODY_MAX_CHARS)),
                    TraceIds.currentOr("-"));
            String msg = extractMessage(body);
            return sanitize(msg == null ? wce.getMessage() : wce.getMessage() + " | " + msg);
        }
        AI_LOG.error("DashScope 流式调用失败 traceId={}", TraceIds.currentOr("-"), error);
        return sanitize(error.getMessage());
    }

    /** 构造 SSE error payload：保留 message，增量附带 traceId（前端未使用时可忽略） */
    public static Map<String, Object> errorPayload(String message) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("message", message == null ? "" : LogMasker.mask(message));
        payload.put("traceId", TraceIds.currentOr("-"));
        return payload;
    }

    /** 仅提取结构化错误消息；非 JSON 响应体不回显到前端 */
    private static String extractMessage(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            Object msg = JSON.parseObject(body).get("message");
            if (msg == null) {
                Object err = JSON.parseObject(body).get("error");
                if (err instanceof Map<?, ?> em) {
                    msg = em.get("message");
                }
            }
            return msg == null ? null : String.valueOf(msg);
        } catch (Exception ignore) {
            return null;
        }
    }

    private static String sanitize(String detail) {
        if (detail == null || detail.isBlank()) {
            return "未知错误";
        }
        return LogMasker.mask(truncate(detail.trim(), DETAIL_MAX_CHARS));
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "...[truncated]";
    }
}
