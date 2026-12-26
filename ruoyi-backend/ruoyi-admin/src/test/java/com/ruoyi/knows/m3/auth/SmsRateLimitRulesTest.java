package com.ruoyi.knows.m3.auth;

import com.ruoyi.knows.auth.DevStubSmsSender;
import com.ruoyi.knows.auth.SmsCodeService;
import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M3 L1 纯逻辑测试：短信验证码 6 位格式、冷却与双桶限流、单次消费即删与错试 5 次锁定。
 */
class SmsRateLimitRulesTest {

    private static KnowsAuthConfig smsConfig(long cooldownSec, int maxPerPhone, int maxPerIp) {
        KnowsAuthConfig cfg = new KnowsAuthConfig();
        cfg.getSms().setCodeTtlSeconds(300L);
        cfg.getSms().setSendCooldownSeconds(cooldownSec);
        cfg.getSms().setMaxDailyPerPhone(maxPerPhone);
        cfg.getSms().setMaxDailyPerIp(maxPerIp);
        return cfg;
    }

    @Test
    void sendAndVerify_shouldConsumeCodeOnceAndRejectReplay() {
        DevStubSmsSender stub = new DevStubSmsSender(null);
        SmsCodeService service = new SmsCodeService(smsConfig(60L, 10, 30), stub);

        SmsCodeService.SendResult sent = service.sendCode("13800138000", "login", "127.0.0.1");
        assertEquals("138****8000", sent.maskedPhone());
        assertEquals("login", sent.scene());

        String code = stub.getLastCode("13800138000", "login");
        assertNotNull(code);
        assertTrue(code.matches("^\\d{6}$"));

        // 首次核验通过
        assertDoesNotThrow(() -> service.verifyAndConsume("13800138000", "login", code));

        // 验证码单次消费即删，重复使用必拒
        KnowsBizException replay = assertThrows(KnowsBizException.class,
                () -> service.verifyAndConsume("13800138000", "login", code));
        assertEquals(KnowsErrorCode.AUTH_SMS_CODE_INVALID, replay.getErrorCode());
    }

    @Test
    void cooldownAndIpDailyLimit_shouldTriggerRateLimitedError() {
        DevStubSmsSender stub = new DevStubSmsSender(null);
        SmsCodeService service = new SmsCodeService(smsConfig(60L, 10, 2), stub);

        service.sendCode("13800138001", "login", "10.0.0.9");
        // 同手机号冷却期内重复发触发限流
        KnowsBizException cd = assertThrows(KnowsBizException.class,
                () -> service.sendCode("13800138001", "login", "10.0.0.9"));
        assertEquals(KnowsErrorCode.AUTH_SMS_RATE_LIMITED, cd.getErrorCode());

        // 换手机号消耗第 2 次 IP 配额成功，第 3 次触发 IP 日上限
        service.sendCode("13800138002", "login", "10.0.0.9");
        KnowsBizException ipLimited = assertThrows(KnowsBizException.class,
                () -> service.sendCode("13800138003", "login", "10.0.0.9"));
        assertEquals(KnowsErrorCode.AUTH_SMS_RATE_LIMITED, ipLimited.getErrorCode());
    }

    @Test
    void wrongCodeAttempts_shouldInvalidateCodeAfterFiveFailures() {
        DevStubSmsSender stub = new DevStubSmsSender(null);
        SmsCodeService service = new SmsCodeService(smsConfig(60L, 10, 30), stub);

        service.sendCode("13800138010", "bind", "127.0.0.1");
        String realCode = stub.getLastCode("13800138010", "bind");
        String wrongCode = "000000".equals(realCode) ? "111111" : "000000";

        for (int i = 0; i < SmsCodeService.MAX_VERIFY_ATTEMPTS; i++) {
            assertThrows(KnowsBizException.class,
                    () -> service.verifyAndConsume("13800138010", "bind", wrongCode));
        }
        // 超过 5 次错试后，原真验证码也已作废
        KnowsBizException locked = assertThrows(KnowsBizException.class,
                () -> service.verifyAndConsume("13800138010", "bind", realCode));
        assertEquals(KnowsErrorCode.AUTH_SMS_CODE_INVALID, locked.getErrorCode());
    }
}
