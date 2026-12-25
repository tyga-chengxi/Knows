package com.ruoyi.knows.common.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：日志脱敏正反例（邮箱/手机号/身份证/密钥/口令），
 * 以及 logback MaskingConverter 对消息的统一兜底。
 */
class LogMaskerTest {

    @Test
    void masksEmailPhoneIdCardAndSecrets() {
        String raw = "to=zhangsan@example.com phone=13800138000 id=11010519491231002X "
                + "apiKey=sk-test-abcdefgh12345678 Authorization: Bearer abcdefghijklmnop "
                + "password=Passw0rd123 tokenUsage=512";

        String masked = LogMasker.mask(raw);

        assertThat(masked)
                .doesNotContain("zhangsan@example.com")
                .doesNotContain("13800138000")
                .doesNotContain("11010519491231002X")
                .doesNotContain("sk-test-abcdefgh12345678")
                .doesNotContain("abcdefghijklmnop")
                .doesNotContain("Passw0rd123")
                .contains("to=z***@example.com")
                .contains("phone=138****8000")
                .contains("id=110***********002X")
                .contains("apiKey=***")
                .contains("Authorization: ***")
                .contains("password=***")
                .contains("tokenUsage=512");
    }

    @Test
    void maskEmailKeepsFirstCharAndDomain() {
        assertThat(LogMasker.maskEmail("zhangsan@example.com")).isEqualTo("z***@example.com");
        assertThat(LogMasker.maskEmail("a@b.com")).isEqualTo("a***@b.com");
        assertThat(LogMasker.maskEmail("  lisi@corp.cn  ")).isEqualTo("l***@corp.cn");
    }

    @Test
    void maskEmailPassesThroughNullBlankAndMalformedValues() {
        assertThat(LogMasker.maskEmail(null)).isNull();
        assertThat(LogMasker.maskEmail("")).isEmpty();
        assertThat(LogMasker.maskEmail("   ")).isEqualTo("   ");
        assertThat(LogMasker.maskEmail("not-an-email")).isEqualTo("not-an-email");
        assertThat(LogMasker.maskEmail("@example.com")).isEqualTo("@example.com");
        assertThat(LogMasker.maskEmail("user@")).isEqualTo("user@");
    }

    @Test
    void leavesOrdinaryBusinessTextUntouched() {
        String normal = "sessionId=abc123 traceId=0123456789abcdef0123456789abcdef round=3 "
                + "cost=120ms knowledgeId=1001 status=401 date=2026-12-25 fileSize=1048576";

        assertThat(LogMasker.mask(normal)).isEqualTo(normal);
    }

    @Test
    void maskingIsIdempotentAndNullSafe() {
        String raw = "mail zhangsan@example.com tel 13912345678 key sk-test-1234567890";
        String once = LogMasker.mask(raw);
        assertThat(LogMasker.mask(once)).isEqualTo(once);
        assertThat(LogMasker.mask(null)).isNull();
        assertThat(LogMasker.mask("")).isEmpty();
    }

    @Test
    void maskingConverterMasksFormattedLogMessage() {
        LoggerContext context = new LoggerContext();
        ch.qos.logback.classic.Logger logger = context.getLogger("masking-test");
        LoggingEvent event = new LoggingEvent("masking-test", logger, Level.INFO,
                "发送失败 to=zhangsan@example.com phone=13800138000", null, null);

        String converted = new MaskingConverter().convert(event);

        assertThat(converted)
                .isEqualTo("发送失败 to=z***@example.com phone=138****8000")
                .doesNotContain("zhangsan@example.com")
                .doesNotContain("13800138000");
    }

    @Test
    void maskingConverterKeepsOrdinaryMessageAndHandlesNull() {
        LoggerContext context = new LoggerContext();
        ch.qos.logback.classic.Logger logger = context.getLogger("masking-test");
        LoggingEvent event = new LoggingEvent("masking-test", logger, Level.INFO,
                "普通业务日志 round=3 cost=120ms", null, null);

        assertThat(new MaskingConverter().convert(event)).isEqualTo("普通业务日志 round=3 cost=120ms");

        LoggingEvent empty = new LoggingEvent("masking-test", logger, Level.INFO, null, null, null);
        assertThat(new MaskingConverter().convert(empty)).isNull();
    }
}
