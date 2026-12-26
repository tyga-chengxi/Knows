package com.ruoyi.knows.ratelimit;

/**
 * 单次限流判定结果。
 */
public record RateLimitDecision(
        boolean allowed,
        long current,
        long limit,
        long retryAfterSeconds,
        boolean degraded,
        String dimension
) {
    public static RateLimitDecision allowed(long current, long limit, String dimension) {
        return new RateLimitDecision(true, current, limit, 0L, false, dimension);
    }

    public static RateLimitDecision blocked(long current, long limit, long retryAfterSeconds, String dimension) {
        return new RateLimitDecision(false, current, limit, Math.max(1L, retryAfterSeconds), false, dimension);
    }

    public static RateLimitDecision degradedAllowed(long limit, String dimension) {
        return new RateLimitDecision(true, 0L, limit, 0L, true, dimension);
    }

    public static RateLimitDecision degradedBlocked(long limit, long retryAfterSeconds, String dimension) {
        return new RateLimitDecision(false, limit + 1, limit, Math.max(1L, retryAfterSeconds), true, dimension);
    }
}
