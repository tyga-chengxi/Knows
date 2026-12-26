package com.ruoyi.knows.m5.ratelimit;

import com.ruoyi.knows.contract.ApiErrorResponse;
import com.ruoyi.knows.contract.KnowsContractExceptionHandler;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.ratelimit.KnowsRateLimitException;
import com.ruoyi.knows.ratelimit.KnowsRateLimiter;
import com.ruoyi.knows.ratelimit.RateLimitDecision;
import com.ruoyi.knows.ratelimit.RateLimitFailureMode;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M5 L2 隔离集成测试：基于 Testcontainers 真实 Redis 执行 Lua 分布式限流脚本，
 * 验证精准超限拦截（429 RATE_LIMITED + Retry-After）以及短窗口过期后自动放行恢复。
 */
class DistributedRateLimitIT extends AbstractIsolatedDbIT {

    @Autowired
    private KnowsRateLimiter rateLimiter;

    @Autowired
    private KnowsContractExceptionHandler exceptionHandler;

    @Test
    void redisLuaRateLimit_shouldBlockOverLimitAndResetAfterWindowExpires() throws Exception {
        String rule = "it-burst";
        String subject = "user-9001";
        int windowSeconds = 2;
        int limit = 2;

        RateLimitDecision first = rateLimiter.tryAcquire(
                rule, "user", subject, windowSeconds, limit, RateLimitFailureMode.FAIL_CLOSED);
        RateLimitDecision second = rateLimiter.tryAcquire(
                rule, "user", subject, windowSeconds, limit, RateLimitFailureMode.FAIL_CLOSED);
        RateLimitDecision third = rateLimiter.tryAcquire(
                rule, "user", subject, windowSeconds, limit, RateLimitFailureMode.FAIL_CLOSED);

        assertTrue(first.allowed());
        assertEquals(1L, first.current());
        assertTrue(second.allowed());
        assertEquals(2L, second.current());
        assertFalse(third.allowed(), "第 3 次请求应被真实 Redis Lua 拦截");
        assertEquals(3L, third.current());
        assertTrue(third.retryAfterSeconds() >= 1L && third.retryAfterSeconds() <= windowSeconds);

        ResponseEntity<ApiErrorResponse> response = exceptionHandler.handleRateLimit(
                new KnowsRateLimitException(rule, third.dimension(), third.retryAfterSeconds(), third.limit(), third.current()));
        assertEquals(429, response.getStatusCode().value());
        assertEquals(String.valueOf(third.retryAfterSeconds()), response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertNotNull(response.getBody());
        assertEquals(KnowsErrorCode.RATE_LIMITED.code(), response.getBody().code());

        Thread.sleep(2200L);
        RateLimitDecision afterReset = rateLimiter.tryAcquire(
                rule, "user", subject, windowSeconds, limit, RateLimitFailureMode.FAIL_CLOSED);
        assertTrue(afterReset.allowed(), "TTL 过期后窗口应自动重置放行");
        assertEquals(1L, afterReset.current());
    }
}
