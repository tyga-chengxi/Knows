package com.ruoyi.knows.ratelimit;

import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.ip.IpUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;

/**
 * M5 分布式限流切面：拦截 {@link KnowsRateLimit} 标注的控制器方法，优先应用配置覆盖阈值；
 * 任一维度超限时抛 {@link KnowsRateLimitException}，由契约异常处理器返回 HTTP 429 + Retry-After。
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 50)
public class KnowsRateLimitAspect {

    private final KnowsRateLimiter rateLimiter;
    private final KnowsRateLimitConfig config;

    public KnowsRateLimitAspect(KnowsRateLimiter rateLimiter, KnowsRateLimitConfig config) {
        this.rateLimiter = rateLimiter;
        this.config = config;
    }

    @Before("@annotation(rateLimit)")
    public void enforce(JoinPoint joinPoint, KnowsRateLimit rateLimit) {
        if (rateLimit == null || (config != null && !config.isEnabled())) {
            return;
        }
        String rule = rateLimit.rule();
        KnowsRateLimitConfig.RuleSpec override = config == null ? null : config.findRule(rule);
        if (override != null && Boolean.FALSE.equals(override.getEnabled())) {
            return;
        }
        int windowSeconds = override != null && override.getWindowSeconds() != null
                ? override.getWindowSeconds() : rateLimit.windowSeconds();
        int maxRequests = override != null && override.getMaxRequests() != null
                ? override.getMaxRequests() : rateLimit.maxRequests();
        RateLimitFailureMode failureMode = override != null && override.getFailureMode() != null
                ? override.getFailureMode() : rateLimit.failureMode();

        String clientIp = resolveClientIp();
        Long userId = resolveUserId();

        switch (rateLimit.dimension()) {
            case GLOBAL -> checkBucket(rule, "global", "all", windowSeconds, maxRequests, failureMode);
            case IP -> checkBucket(rule, "ip", clientIp, windowSeconds, maxRequests, failureMode);
            case USER -> {
                if (userId != null) {
                    checkBucket(rule, "user", String.valueOf(userId), windowSeconds, maxRequests, failureMode);
                } else {
                    checkBucket(rule, "ip", clientIp, windowSeconds, maxRequests, failureMode);
                }
            }
            case IP_AND_USER -> {
                checkBucket(rule, "ip", clientIp, windowSeconds, maxRequests, failureMode);
                if (userId != null) {
                    checkBucket(rule, "user", String.valueOf(userId), windowSeconds, maxRequests, failureMode);
                }
            }
            case ACCOUNT_OR_IP -> {
                checkBucket(rule, "ip", clientIp, windowSeconds, maxRequests, failureMode);
                String account = extractAccount(joinPoint == null ? null : joinPoint.getArgs(), rateLimit.keyParam());
                if (account != null && !account.isBlank()) {
                    checkBucket(rule, "account", KnowsRateLimiter.hashSensitiveSubject(account),
                            windowSeconds, maxRequests, failureMode);
                }
            }
        }
    }

    private void checkBucket(String rule, String dimension, String subject,
                             int windowSeconds, int maxRequests, RateLimitFailureMode failureMode) {
        RateLimitDecision decision = rateLimiter.tryAcquire(
                rule, dimension, subject, windowSeconds, maxRequests, failureMode);
        if (!decision.allowed()) {
            throw new KnowsRateLimitException(
                    rule, dimension, decision.retryAfterSeconds(), decision.limit(), decision.current());
        }
    }

    protected String resolveClientIp() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
                HttpServletRequest req = attrs.getRequest();
                String ip = IpUtils.getIpAddr(req);
                if (ip != null && !ip.isBlank()) {
                    return ip.trim();
                }
            }
        } catch (Exception ignored) {
            // 非 Web 上下文回落 local
        }
        return "local";
    }

    protected Long resolveUserId() {
        try {
            return SecurityUtils.getUserId();
        } catch (Exception ignored) {
            return null;
        }
    }

    static String extractAccount(Object[] args, String keyParam) {
        if (args == null || args.length == 0) {
            return null;
        }
        String[] candidateKeys = (keyParam != null && !keyParam.isBlank())
                ? new String[]{keyParam.trim(), "phone", "username"}
                : new String[]{"phone", "username"};
        for (Object arg : args) {
            if (arg instanceof Map<?, ?> map) {
                for (String key : candidateKeys) {
                    Object val = map.get(key);
                    if (val != null && !String.valueOf(val).isBlank()) {
                        return String.valueOf(val).trim();
                    }
                }
            }
        }
        return null;
    }
}
