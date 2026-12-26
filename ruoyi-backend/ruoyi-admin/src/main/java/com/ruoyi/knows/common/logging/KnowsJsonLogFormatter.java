package com.ruoyi.knows.common.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * M5 零外部依赖结构化 JSON 日志格式化器：
 * 统一输出单行 RFC 8259 JSON，对 message 与异常堆栈强制走 {@link LogMasker#mask(String)} 脱敏，
 * 并自动提取 traceId / userId / sessionId / taskId / turnId MDC 关联字段供 Loki/Promtail 检索。
 */
public final class KnowsJsonLogFormatter {

    private static final int MAX_EXCEPTION_CHARS = 8192;
    private static final DateTimeFormatter ISO_UTC = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    private KnowsJsonLogFormatter() {
    }

    public static String format(ILoggingEvent event, String serviceName, String instanceName) {
        if (event == null) {
            return "{}\n";
        }
        Map<String, String> mdc = event.getMDCPropertyMap();
        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        appendField(sb, "timestamp", ISO_UTC.format(Instant.ofEpochMilli(event.getTimeStamp())), true);
        appendField(sb, "level", event.getLevel() == null ? "INFO" : event.getLevel().toString(), false);
        appendField(sb, "service", safeOrDefault(serviceName, "knows-app"), false);
        appendField(sb, "instance", safeOrDefault(instanceName, "local"), false);
        appendField(sb, "thread", event.getThreadName(), false);
        appendField(sb, "logger", event.getLoggerName(), false);
        appendField(sb, "traceId", mdcValue(mdc, TraceIds.MDC_KEY), false);
        appendField(sb, "userId", mdcValue(mdc, TraceIds.MDC_USER_ID), false);
        appendField(sb, "sessionId", mdcValue(mdc, TraceIds.MDC_SESSION_ID), false);
        appendField(sb, "taskId", mdcValue(mdc, TraceIds.MDC_TASK_ID), false);
        appendField(sb, "turnId", mdcValue(mdc, TraceIds.MDC_TURN_ID), false);
        appendField(sb, "message", LogMasker.mask(event.getFormattedMessage()), false);

        IThrowableProxy throwable = event.getThrowableProxy();
        if (throwable != null) {
            String rawStack = ThrowableProxyUtil.asString(throwable);
            String maskedStack = LogMasker.mask(rawStack);
            if (maskedStack != null && maskedStack.length() > MAX_EXCEPTION_CHARS) {
                maskedStack = maskedStack.substring(0, MAX_EXCEPTION_CHARS) + "...(truncated)";
            }
            appendField(sb, "exception", maskedStack, false);
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static String mdcValue(Map<String, String> mdc, String key) {
        if (mdc == null || key == null) {
            return "";
        }
        String val = mdc.get(key);
        return val == null ? "" : val;
    }

    private static String safeOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static void appendField(StringBuilder sb, String name, String value, boolean first) {
        if (!first) {
            sb.append(',');
        }
        sb.append('"').append(name).append("\":");
        if (value == null) {
            sb.append("\"\"");
            return;
        }
        sb.append('"');
        escapeJson(sb, value);
        sb.append('"');
    }

    private static void escapeJson(StringBuilder sb, String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
    }
}
