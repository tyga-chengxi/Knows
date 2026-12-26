package com.ruoyi.knows.m5.ratelimit;

import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.contract.ApiErrorResponse;
import com.ruoyi.knows.contract.KnowsContractExceptionHandler;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.KnowsRateLimitAspect;
import com.ruoyi.knows.ratelimit.KnowsRateLimitConfig;
import com.ruoyi.knows.ratelimit.KnowsRateLimitException;
import com.ruoyi.knows.ratelimit.KnowsRateLimiter;
import com.ruoyi.knows.ratelimit.RateLimitDecision;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.ratelimit.RateLimitFailureMode;
import org.aspectj.lang.JoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * M5 L1 纯逻辑测试：KnowsRateLimitAspect 多维度/配置覆盖拦截与 429 RATE_LIMITED + Retry-After 契约异常映射。
 */
class KnowsRateLimitAspectAndEnvelopeTest {

    @AfterEach
    void clearTrace() {
        TraceIds.clear();
    }

    static class DummyEndpoints {
        @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.ACCOUNT_OR_IP,
                windowSeconds = 60, maxRequests = 15, failureMode = RateLimitFailureMode.FAIL_CLOSED, keyParam = "phone")
        public void sendSms(Map<String, Object> body) {
        }

        @KnowsRateLimit(rule = "rag", dimension = RateLimitDimension.GLOBAL, windowSeconds = 60, maxRequests = 5)
        public void runEval() {
        }
    }

    @Test
    void aspect_shouldApplyConfigOverrideAndThrowRateLimitExceptionWhenDenied() throws Exception {
        KnowsRateLimiter limiter = mock(KnowsRateLimiter.class);
        when(limiter.tryAcquire(eq("auth"), eq("ip"), eq("10.0.0.8"), eq(30), eq(3), eq(RateLimitFailureMode.FAIL_CLOSED)))
                .thenReturn(RateLimitDecision.allowed(1, 3, "ip"));
        when(limiter.tryAcquire(eq("auth"), eq("account"), anyString(), eq(30), eq(3), eq(RateLimitFailureMode.FAIL_CLOSED)))
                .thenReturn(RateLimitDecision.blocked(4, 3, 22, "account"));

        KnowsRateLimitConfig cfg = new KnowsRateLimitConfig();
        KnowsRateLimitConfig.RuleSpec override = new KnowsRateLimitConfig.RuleSpec();
        override.setWindowSeconds(30);
        override.setMaxRequests(3);
        cfg.getRules().put("auth", override);

        KnowsRateLimitAspect aspect = new KnowsRateLimitAspect(limiter, cfg) {
            @Override
            protected String resolveClientIp() {
                return "10.0.0.8";
            }

            @Override
            protected Long resolveUserId() {
                return null;
            }
        };

        Method m = DummyEndpoints.class.getMethod("sendSms", Map.class);
        KnowsRateLimit ann = m.getAnnotation(KnowsRateLimit.class);
        JoinPoint jp = mock(JoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{Map.of("phone", "13800138000")});

        KnowsRateLimitException ex = assertThrows(KnowsRateLimitException.class, () -> aspect.enforce(jp, ann));
        assertEquals("auth", ex.getRule());
        assertEquals("account", ex.getDimension());
        assertEquals(22L, ex.getRetryAfterSeconds());
    }

    @Test
    void aspect_shouldSkipWhenDisabledAndSupportGlobalDimension() throws Exception {
        KnowsRateLimiter limiter = mock(KnowsRateLimiter.class);
        when(limiter.tryAcquire(eq("rag"), eq("global"), eq("all"), eq(60), eq(5), eq(RateLimitFailureMode.FAIL_OPEN)))
                .thenReturn(RateLimitDecision.allowed(1, 5, "global"));

        KnowsRateLimitConfig cfg = new KnowsRateLimitConfig();
        KnowsRateLimitAspect aspect = new KnowsRateLimitAspect(limiter, cfg);
        KnowsRateLimit ann = DummyEndpoints.class.getMethod("runEval").getAnnotation(KnowsRateLimit.class);

        aspect.enforce(null, ann);
        verify(limiter, times(1)).tryAcquire("rag", "global", "all", 60, 5, RateLimitFailureMode.FAIL_OPEN);

        cfg.setEnabled(false);
        aspect.enforce(null, ann);
        verifyNoMoreInteractions(limiter);
    }

    @Test
    void contractExceptionHandler_shouldMapRateLimitToHttp429WithRetryAfterHeader() {
        TraceIds.set("trace-rl-429");
        KnowsContractExceptionHandler handler = new KnowsContractExceptionHandler();
        KnowsRateLimitException ex = new KnowsRateLimitException("ai-turn", "user", 18L, 20L, 21L);

        ResponseEntity<ApiErrorResponse> resp = handler.handleRateLimit(ex);
        assertEquals(429, resp.getStatusCode().value());
        assertEquals("18", resp.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertNotNull(resp.getBody());
        assertEquals(KnowsErrorCode.RATE_LIMITED.code(), resp.getBody().code());
        assertEquals("trace-rl-429", resp.getBody().traceId());
    }
}
