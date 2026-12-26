package com.ruoyi.knows.ratelimit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * M5 应用层 Redis Lua 分布式限流声明注解（与 sys_role 角色配额 {@code QuotaRateLimiter} 严格正交）。
 *
 * <p>实际窗口与阈值优先读取 {@code knows.rate-limit.rules.<rule>} 配置，未配置时回落注解默认值。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface KnowsRateLimit {

    /** 规则名（对应 knows.rate-limit.rules.<rule>，如 auth / ai-turn / upload / rag / admin-write） */
    String rule();

    /** 限流维度 */
    RateLimitDimension dimension() default RateLimitDimension.IP_AND_USER;

    /** 默认统计窗口（秒） */
    int windowSeconds() default 60;

    /** 默认窗口最大放行次数 */
    int maxRequests() default 60;

    /** Redis 故障时的退化策略 */
    RateLimitFailureMode failureMode() default RateLimitFailureMode.FAIL_OPEN;

    /** ACCOUNT_OR_IP 维度下可选的参数/属性提示名（如 phone / username） */
    String keyParam() default "";
}
