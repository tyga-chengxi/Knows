package com.ruoyi.knows.ratelimit;

/**
 * M5 分布式限流在 Redis 故障时的退化策略（对应决策点 M5-D3A 分级退化）。
 */
public enum RateLimitFailureMode {
    /** 严格保护：Redis 异常时拒绝请求（默认用于登录/短信验证码防爆破） */
    FAIL_CLOSED,
    /** 可用性优先：Redis 异常时放行并上报 degraded 告警指标（默认用于普通业务与 AI 入口） */
    FAIL_OPEN
}
