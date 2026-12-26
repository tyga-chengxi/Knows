package com.ruoyi.knows.common.logging;

import org.slf4j.MDC;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 日志追踪号工具：请求、异步任务与定时任务统一使用 MDC key {@value #MDC_KEY}，
 * HTTP 响应头使用 {@value #HEADER}。追踪号只允许安全字符，避免响应头注入。
 */
public final class TraceIds {

    /** MDC 中保存追踪号的 key（logback 模式以 traceId=%X{traceId:-} 输出） */
    public static final String MDC_KEY = "traceId";
    public static final String MDC_USER_ID = "userId";
    public static final String MDC_SESSION_ID = "sessionId";
    public static final String MDC_TASK_ID = "taskId";
    public static final String MDC_TURN_ID = "turnId";
    /** HTTP 请求/响应头名称 */
    public static final String HEADER = "X-Trace-Id";

    /** 允许外部传入的追踪号：1~64 位字母、数字、点、下划线、连字符 */
    private static final Pattern SAFE_TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private TraceIds() {
    }

    /** 生成 32 位十六进制追踪号（去掉 UUID 连字符） */
    public static String generate() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 校验并规范化外部传入的追踪号；为空或含非法字符时返回 null，由调用方重新生成 */
    public static String normalize(String incoming) {
        if (incoming == null) {
            return null;
        }
        String trimmed = incoming.trim();
        return SAFE_TRACE_ID.matcher(trimmed).matches() ? trimmed : null;
    }

    /** 当前线程 MDC 中的追踪号（可能为 null） */
    public static String current() {
        return MDC.get(MDC_KEY);
    }

    /** 当前线程追踪号，不存在或为空时返回 fallback */
    public static String currentOr(String fallback) {
        String current = current();
        return current == null || current.isBlank() ? fallback : current;
    }

    /** 写入当前线程 MDC */
    public static void set(String traceId) {
        MDC.put(MDC_KEY, traceId);
    }

    /** 清理当前线程 MDC，避免线程复用时串号 */
    public static void clear() {
        MDC.remove(MDC_KEY);
    }
}
