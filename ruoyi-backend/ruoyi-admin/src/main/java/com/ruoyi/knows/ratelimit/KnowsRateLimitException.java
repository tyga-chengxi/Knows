package com.ruoyi.knows.ratelimit;

/**
 * M5 分布式限流超限异常：由契约异常处理器统一映射为 HTTP 429 + Retry-After + RATE_LIMITED 信封。
 */
public class KnowsRateLimitException extends RuntimeException {

    private final String rule;
    private final String dimension;
    private final long retryAfterSeconds;
    private final long limit;
    private final long current;

    public KnowsRateLimitException(String rule, String dimension, long retryAfterSeconds, long limit, long current) {
        super("请求过于频繁，请稍后再试");
        this.rule = rule;
        this.dimension = dimension;
        this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
        this.limit = limit;
        this.current = current;
    }

    public String getRule() {
        return rule;
    }

    public String getDimension() {
        return dimension;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public long getLimit() {
        return limit;
    }

    public long getCurrent() {
        return current;
    }
}
