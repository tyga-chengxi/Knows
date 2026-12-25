package com.ruoyi.knows.common.logging;

import com.ruoyi.knows.utils.AiStreamErrorSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：SSE error payload 增量携带当前 traceId，并对消息做脱敏。
 */
class AiStreamErrorSupportTest {

    @AfterEach
    void clearMdc() {
        TraceIds.clear();
    }

    @Test
    void errorPayloadCarriesCurrentTraceIdAndMasksMessage() {
        TraceIds.set("trace-sse-err-1");

        Map<String, Object> payload = AiStreamErrorSupport.errorPayload(
                "服务异常: mail zhangsan@example.com phone 13800138000");

        assertThat(payload.get("traceId")).isEqualTo("trace-sse-err-1");
        assertThat(payload.get("message"))
                .isEqualTo("服务异常: mail z***@example.com phone 138****8000");
        assertThat((String) payload.get("message"))
                .doesNotContain("zhangsan@example.com")
                .doesNotContain("13800138000");
    }

    @Test
    void errorPayloadFallsBackWhenNoTraceIdPresent() {
        Map<String, Object> payload = AiStreamErrorSupport.errorPayload("服务异常: token=abc123456");

        assertThat(payload.get("traceId")).isEqualTo("-");
        assertThat(payload.get("message")).isEqualTo("服务异常: token=***");
    }
}
