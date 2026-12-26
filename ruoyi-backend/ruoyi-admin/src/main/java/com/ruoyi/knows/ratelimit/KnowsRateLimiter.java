package com.ruoyi.knows.ratelimit;

import com.ruoyi.knows.observability.KnowsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * M5 Redis Lua 分布式限流器：在 {@code redis-core} 执行单次往返原子固定窗口计数脚本，
 * 支持 IP / USER / GLOBAL / ACCOUNT 维度与分级故障退化（认证 fail-closed，普通业务 fail-open + 告警指标）。
 */
@Component
public class KnowsRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(KnowsRateLimiter.class);

    /**
     * 原子窗口计数 Lua：
     * KEYS[1] = 限流键，ARGV[1] = 窗口秒数，ARGV[2] = 上限次数。
     * 返回：{allowed(0|1), currentCount, limit, ttlSeconds}
     */
    public static final String LUA_SCRIPT_TEXT =
            "local current = redis.call('INCR', KEYS[1]) "
                    + "local window = tonumber(ARGV[1]) "
                    + "local limit = tonumber(ARGV[2]) "
                    + "if current == 1 then redis.call('EXPIRE', KEYS[1], window) end "
                    + "local ttl = redis.call('TTL', KEYS[1]) "
                    + "if ttl < 0 then redis.call('EXPIRE', KEYS[1], window) ttl = window end "
                    + "if current > limit then return {0, current, limit, ttl} end "
                    + "return {1, current, limit, ttl}";

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> RATE_LIMIT_SCRIPT = new DefaultRedisScript<>();

    static {
        RATE_LIMIT_SCRIPT.setScriptText(LUA_SCRIPT_TEXT);
        RATE_LIMIT_SCRIPT.setResultType(List.class);
    }

    private final StringRedisTemplate coreTemplate;
    private final KnowsRateLimitConfig config;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public KnowsRateLimiter(
            @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
            KnowsRateLimitConfig config) {
        this.coreTemplate = coreTemplate;
        this.config = config;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    /** 执行单个限流桶判定；不抛出异常，由调用方按 {@link RateLimitDecision#allowed()} 处理 */
    public RateLimitDecision tryAcquire(String rule, String dimension, String subject,
                                        int windowSeconds, int maxRequests,
                                        RateLimitFailureMode failureMode) {
        int safeWindow = Math.max(1, windowSeconds);
        int safeLimit = Math.max(1, maxRequests);
        String safeRule = sanitizeSegment(rule, "default");
        String safeDim = sanitizeSegment(dimension, "ip");
        String redisKey = buildKey(config == null ? "knows:rl" : config.getKeyPrefix(), safeRule, safeDim, subject);
        RateLimitFailureMode effectiveMode = failureMode != null ? failureMode
                : (config != null && config.getDefaultFailureMode() != null
                ? config.getDefaultFailureMode() : RateLimitFailureMode.FAIL_OPEN);

        if (coreTemplate == null) {
            return handleDegraded(safeRule, safeDim, safeLimit, safeWindow, effectiveMode, "redis_unavailable");
        }
        try {
            @SuppressWarnings("unchecked")
            List<Object> result = coreTemplate.execute(
                    RATE_LIMIT_SCRIPT,
                    List.of(redisKey),
                    String.valueOf(safeWindow),
                    String.valueOf(safeLimit));
            RateLimitDecision decision = decodeResult(result, safeLimit, safeWindow, safeDim);
            metrics.recordRateLimit(safeRule, safeDim, decision.allowed() ? "allowed" : "blocked");
            return decision;
        } catch (Exception e) {
            return handleDegraded(safeRule, safeDim, safeLimit, safeWindow, effectiveMode, e.getMessage());
        }
    }

    private RateLimitDecision handleDegraded(String rule, String dim, int limit, int windowSeconds,
                                             RateLimitFailureMode mode, String reason) {
        if (mode == RateLimitFailureMode.FAIL_CLOSED) {
            metrics.recordRateLimit(rule, dim, "degraded_blocked");
            log.warn("[RateLimit] Redis 异常按 fail-closed 拒绝: rule={} dim={} reason={}", rule, dim, reason);
            return RateLimitDecision.degradedBlocked(limit, Math.min(windowSeconds, 30), dim);
        }
        metrics.recordRateLimit(rule, dim, "degraded_allowed");
        log.warn("[RateLimit] Redis 异常按 fail-open 降级放行: rule={} dim={} reason={}", rule, dim, reason);
        return RateLimitDecision.degradedAllowed(limit, dim);
    }

    public static RateLimitDecision decodeResult(List<?> raw, int limit, int windowSeconds, String dimension) {
        if (raw == null || raw.size() < 4) {
            return RateLimitDecision.allowed(1L, limit, dimension);
        }
        long allowedFlag = toLong(raw.get(0), 1L);
        long current = toLong(raw.get(1), 1L);
        long resolvedLimit = toLong(raw.get(2), limit);
        long ttl = Math.max(1L, toLong(raw.get(3), windowSeconds));
        if (allowedFlag == 1L) {
            return RateLimitDecision.allowed(current, resolvedLimit, dimension);
        }
        return RateLimitDecision.blocked(current, resolvedLimit, ttl, dimension);
    }

    public static String buildKey(String prefix, String rule, String dimension, String subject) {
        String p = (prefix == null || prefix.isBlank()) ? "knows:rl" : prefix.trim();
        String r = sanitizeSegment(rule, "default");
        String d = sanitizeSegment(dimension, "ip");
        String s = sanitizeSubject(subject);
        return p + ":" + r + ":" + d + ":" + s;
    }

    /** 对手机号/账号等敏感主体做短 SHA-256 哈希，防止 PII 出现在 Redis key 监控与日志中 */
    public static String hashSensitiveSubject(String raw) {
        if (raw == null || raw.isBlank()) {
            return "anon";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (Exception e) {
            return "anon";
        }
    }

    private static String sanitizeSegment(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String cleaned = value.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "_");
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    private static String sanitizeSubject(String subject) {
        if (subject == null || subject.isBlank()) {
            return "anon";
        }
        String cleaned = subject.trim().replaceAll("[^A-Za-z0-9._:-]", "_");
        return cleaned.length() <= 64 ? cleaned : cleaned.substring(0, 64);
    }

    private static long toLong(Object val, long fallback) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        if (val != null) {
            try {
                return Long.parseLong(String.valueOf(val).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
