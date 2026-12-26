package com.ruoyi.knows.m5.ratelimit;

import com.ruoyi.knows.observability.KnowsMetrics;
import com.ruoyi.knows.observability.KnowsObservabilityMetrics;
import com.ruoyi.knows.ratelimit.KnowsRateLimitConfig;
import com.ruoyi.knows.ratelimit.KnowsRateLimiter;
import com.ruoyi.knows.ratelimit.RateLimitDecision;
import com.ruoyi.knows.ratelimit.RateLimitFailureMode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * M5 L1 纯逻辑测试：KnowsRateLimiter 键构造、敏感主体脱敏哈希、Lua 返回解码与 fail-closed / fail-open 分级退化。
 */
class KnowsRateLimiterRulesTest {

    @Test
    void keyConstructionAndSensitiveHashing_shouldBeDeterministicAndMaskPii() {
        String key = KnowsRateLimiter.buildKey("knows:rl", "AI-Turn", "User", "42");
        assertEquals("knows:rl:ai-turn:user:42", key);

        String hash1 = KnowsRateLimiter.hashSensitiveSubject("13812345678");
        String hash2 = KnowsRateLimiter.hashSensitiveSubject(" 13812345678 ");
        assertEquals(hash1, hash2);
        assertEquals(16, hash1.length());
        assertFalse(hash1.contains("13812345678"));
    }

    @Test
    void decodeResult_shouldParseAllowedAndBlockedWithRetryAfter() {
        RateLimitDecision ok = KnowsRateLimiter.decodeResult(List.of(1L, 3L, 10L, 45L), 10, 60, "ip");
        assertTrue(ok.allowed());
        assertEquals(3L, ok.current());
        assertEquals(10L, ok.limit());

        RateLimitDecision blocked = KnowsRateLimiter.decodeResult(List.of(0L, 11L, 10L, 27L), 10, 60, "ip");
        assertFalse(blocked.allowed());
        assertEquals(27L, blocked.retryAfterSeconds());
        assertEquals("ip", blocked.dimension());
    }

    @Test
    void redisError_shouldRespectFailClosedForAuthAndFailOpenForBusiness() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any()))
                .thenThrow(new RuntimeException("redis down"));

        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        KnowsRateLimiter limiter = new KnowsRateLimiter(redis, new KnowsRateLimitConfig());
        limiter.setMetrics(new KnowsObservabilityMetrics(registry));

        RateLimitDecision authDecision = limiter.tryAcquire(
                "auth", "ip", "1.2.3.4", 60, 15, RateLimitFailureMode.FAIL_CLOSED);
        assertFalse(authDecision.allowed(), "认证入口 Redis 异常必须 fail-closed");
        assertTrue(authDecision.degraded());
        assertTrue(authDecision.retryAfterSeconds() >= 1L);

        RateLimitDecision bizDecision = limiter.tryAcquire(
                "ai-turn", "user", "42", 60, 20, RateLimitFailureMode.FAIL_OPEN);
        assertTrue(bizDecision.allowed(), "普通业务入口 Redis 异常按 M5-D3A fail-open");
        assertTrue(bizDecision.degraded());

        assertEquals(1.0, registry.get(KnowsMetrics.RATE_LIMIT_REQUESTS_TOTAL)
                .tag("rule", "auth").tag("outcome", "degraded_blocked").counter().count());
        assertEquals(1.0, registry.get(KnowsMetrics.RATE_LIMIT_REQUESTS_TOTAL)
                .tag("rule", "ai-turn").tag("outcome", "degraded_allowed").counter().count());
    }
}
