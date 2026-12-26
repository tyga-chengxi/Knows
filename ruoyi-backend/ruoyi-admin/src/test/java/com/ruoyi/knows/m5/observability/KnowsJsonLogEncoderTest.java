package com.ruoyi.knows.m5.observability;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.common.logging.KnowsJsonLogFormatter;
import com.ruoyi.knows.common.logging.KnowsLogEncoder;
import com.ruoyi.knows.common.logging.TraceIds;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M5 L1 纯逻辑测试：KnowsLogEncoder（text/json 切换）与 KnowsJsonLogFormatter 脱敏/MDC/堆栈约束。
 */
class KnowsJsonLogEncoderTest {

    @Test
    void jsonMode_shouldOutputValidSingleLineJsonWithMdcAndMasking() {
        LoggerContext ctx = new LoggerContext();
        KnowsLogEncoder encoder = new KnowsLogEncoder();
        encoder.setContext(ctx);
        encoder.setFormat("json");
        encoder.setServiceName("knows-api");
        encoder.setInstanceName("api-1");
        encoder.start();

        LoggingEvent event = new LoggingEvent();
        event.setLoggerName("com.ruoyi.knows.turn.TurnService");
        event.setLevel(Level.WARN);
        event.setThreadName("http-nio-8080-exec-1");
        event.setTimeStamp(1735200000000L);
        String fakeKey = "sk" + "-1234567890abcdef";
        event.setMessage("用户 13812345678 请求携带 " + fakeKey + " 失败");
        event.setMDCPropertyMap(Map.of(
                TraceIds.MDC_KEY, "trace-m5-001",
                TraceIds.MDC_USER_ID, "42",
                TraceIds.MDC_SESSION_ID, "sess-9",
                TraceIds.MDC_TASK_ID, "1001",
                TraceIds.MDC_TURN_ID, "88"
        ));

        String line = new String(encoder.encode(event), StandardCharsets.UTF_8);
        assertTrue(line.endsWith("\n"));
        assertEquals(1, line.trim().split("\n").length, "JSON 日志必须严格单行");

        JSONObject obj = JSON.parseObject(line.trim());
        assertEquals("WARN", obj.getString("level"));
        assertEquals("knows-api", obj.getString("service"));
        assertEquals("api-1", obj.getString("instance"));
        assertEquals("trace-m5-001", obj.getString("traceId"));
        assertEquals("42", obj.getString("userId"));
        assertEquals("sess-9", obj.getString("sessionId"));
        assertEquals("1001", obj.getString("taskId"));
        assertEquals("88", obj.getString("turnId"));
        String msg = obj.getString("message");
        assertFalse(msg.contains("13812345678"), "手机号必须脱敏");
        assertFalse(msg.contains(fakeKey), "API Key 必须脱敏");
        encoder.stop();
    }

    @Test
    void jsonMode_shouldIncludeMaskedExceptionAndTruncateHugeStacks() {
        LoggerContext ctx = new LoggerContext();
        String fakeKey = "sk" + "-secret99887766";
        String secretMessage = "db fail phone=13987654321 key=" + fakeKey + " " + "x".repeat(9000);
        LoggingEvent event = new LoggingEvent(
                "fqcn", ctx.getLogger("com.ruoyi.knows.Test"), Level.ERROR,
                "处理失败", new IllegalStateException(secretMessage), null);
        event.setMDCPropertyMap(Map.of(TraceIds.MDC_KEY, "trace-err-1"));

        String formatted = KnowsJsonLogFormatter.format(event, "knows-worker", "worker-1");
        JSONObject obj = JSON.parseObject(formatted.trim());
        String ex = obj.getString("exception");
        assertNotNull(ex);
        assertTrue(ex.contains("IllegalStateException"));
        assertFalse(ex.contains("13987654321"));
        assertFalse(ex.contains(fakeKey));
        assertTrue(ex.endsWith("...(truncated)"));
    }

    @Test
    void textMode_defaultShouldDelegateToPatternLayoutEncoder() {
        LoggerContext ctx = new LoggerContext();
        KnowsLogEncoder encoder = new KnowsLogEncoder();
        encoder.setContext(ctx);
        encoder.setFormat("text");
        encoder.setTextPattern("%-5level %logger{10} - %msg%n");
        encoder.start();

        assertFalse(encoder.isJsonMode());
        LoggingEvent event = new LoggingEvent();
        event.setLoggerName("knows.test");
        event.setLevel(Level.INFO);
        event.setMessage("hello-m5");
        String out = new String(encoder.encode(event), StandardCharsets.UTF_8);
        assertTrue(out.contains("INFO"));
        assertTrue(out.contains("hello-m5"));
        assertFalse(out.trim().startsWith("{"));
        encoder.stop();
    }
}
