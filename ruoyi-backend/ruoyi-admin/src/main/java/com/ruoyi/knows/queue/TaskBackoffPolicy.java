package com.ruoyi.knows.queue;

import java.time.Duration;
import java.util.Properties;
import java.util.Random;

/**
 * M1 任务退避策略（纯逻辑，可无 Spring 测试）。
 *
 * <p>delay = min(maxDelay, round(min(maxDelay, base * 2^(attempt-1)) * (1 + jitter)))，
 * jitter 为 [-jitterRatio, +jitterRatio] 内均匀随机，attempt 从 1 开始。</p>
 */
public class TaskBackoffPolicy {

    public static final long DEFAULT_BASE_DELAY_MS = 30_000L;
    public static final long DEFAULT_MAX_DELAY_MS = 600_000L;
    public static final double DEFAULT_JITTER_RATIO = 0.1d;

    private static final String[] BASE_KEYS = {
            "baseDelayMs", "base-delay-ms", "knows.queue.retry.base-delay-ms"
    };
    private static final String[] MAX_KEYS = {
            "maxDelayMs", "max-delay-ms", "knows.queue.retry.max-delay-ms"
    };
    private static final String[] JITTER_KEYS = {
            "jitterRatio", "jitter-ratio", "knows.queue.retry.jitter-ratio"
    };

    private final long baseDelayMs;
    private final long maxDelayMs;
    private final double jitterRatio;
    private final Random random;

    public TaskBackoffPolicy() {
        this(DEFAULT_BASE_DELAY_MS, DEFAULT_MAX_DELAY_MS, DEFAULT_JITTER_RATIO, new Random());
    }

    public TaskBackoffPolicy(long baseDelayMs, long maxDelayMs, double jitterRatio) {
        this(baseDelayMs, maxDelayMs, jitterRatio, new Random());
    }

    public TaskBackoffPolicy(long baseDelayMs, long maxDelayMs, double jitterRatio, Random random) {
        this.baseDelayMs = Math.max(1L, baseDelayMs);
        this.maxDelayMs = Math.max(1L, maxDelayMs);
        this.jitterRatio = Math.max(0d, Math.min(1d, jitterRatio));
        this.random = random == null ? new Random() : random;
    }

    public Duration nextDelay(int attempt) {
        return Duration.ofMillis(nextDelayMillis(attempt));
    }

    public long nextDelayMillis(int attempt) {
        return compute(attempt, baseDelayMs, maxDelayMs, jitterRatio, random);
    }

    public Duration nextDelay(int attempt, Properties props) {
        long base = readLong(props, BASE_KEYS, baseDelayMs);
        long max = readLong(props, MAX_KEYS, maxDelayMs);
        double jitter = readDouble(props, JITTER_KEYS, jitterRatio);
        return Duration.ofMillis(compute(attempt, Math.max(1L, base), Math.max(1L, max),
                Math.max(0d, Math.min(1d, jitter)), random));
    }

    public boolean shouldRetry(int attemptCount, int maxAttempts) {
        return attemptCount < maxAttempts;
    }

    /** 永久失败不重试；其他异常（含可重试与未知异常）按剩余尝试次数判断 */
    public boolean shouldRetry(Throwable error, int attemptCount, int maxAttempts) {
        if (error == null || error instanceof TaskPermanentException) {
            return false;
        }
        return shouldRetry(attemptCount, maxAttempts);
    }

    public long getBaseDelayMs() {
        return baseDelayMs;
    }

    public long getMaxDelayMs() {
        return maxDelayMs;
    }

    public double getJitterRatio() {
        return jitterRatio;
    }

    private static long compute(int attempt, long base, long max, double jitterRatio, Random random) {
        int normalizedAttempt = Math.max(1, attempt);
        int exponent = Math.min(normalizedAttempt - 1, 30);
        double raw = base * Math.pow(2d, exponent);
        double capped = Math.min(max, raw);
        double jitter = (random.nextDouble() * 2d - 1d) * jitterRatio;
        long delay = Math.round(capped * (1d + jitter));
        return Math.max(0L, Math.min(max, delay));
    }

    private static long readLong(Properties props, String[] keys, long fallback) {
        if (props == null) {
            return fallback;
        }
        for (String key : keys) {
            String value = props.getProperty(key);
            if (value != null && !value.isBlank()) {
                try {
                    return Long.parseLong(value.trim());
                } catch (NumberFormatException ignored) {
                    // 非法配置值继续回落
                }
            }
        }
        return fallback;
    }

    private static double readDouble(Properties props, String[] keys, double fallback) {
        if (props == null) {
            return fallback;
        }
        for (String key : keys) {
            String value = props.getProperty(key);
            if (value != null && !value.isBlank()) {
                try {
                    return Double.parseDouble(value.trim());
                } catch (NumberFormatException ignored) {
                    // 非法配置值继续回落
                }
            }
        }
        return fallback;
    }
}
