package com.ruoyi.knows.common.sse;

import com.ruoyi.common.exception.ServiceException;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 流式会话占位注册表：同一 sessionId 同时只允许一个流式请求。
 * Redis 原子占位（唯一 token + TTL 5 分钟）跨实例生效，本地活动表做快速拒绝与兜底。
 * 重复进入返回 409；Redis 异常按成本保护失败关闭返回 503。
 */
@Component
public class SseStreamRegistry {

    private static final Logger log = LoggerFactory.getLogger(SseStreamRegistry.class);

    private static final String KEY_PREFIX = "knows:stream:";
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final long TTL_MS = TTL.toMillis();

    private static final String RELEASE_SCRIPT =
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('DEL', KEYS[1]) else return 0 end";

    private final RedissonClient redissonClient;
    private final ConcurrentHashMap<String, LocalEntry> active = new ConcurrentHashMap<>();

    public SseStreamRegistry(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    /** 申请会话流式占位（等价于 tryAcquire） */
    public Lease acquire(String sessionId) {
        return tryAcquire(sessionId);
    }

    /** 尝试申请会话流式占位；同会话已有活动流抛 409，Redis 异常抛 503 */
    public Lease tryAcquire(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new ServiceException("会话ID不能为空", org.springframework.http.HttpStatus.BAD_REQUEST.value());
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        if (!reserveLocal(sessionId, token)) {
            throw new ServiceException("当前会话正在生成回复，请稍候", HttpStatus.CONFLICT.value());
        }
        boolean acquired;
        try {
            acquired = redissonClient.getBucket(KEY_PREFIX + sessionId, StringCodec.INSTANCE)
                    .setIfAbsent(token, TTL);
        } catch (Exception e) {
            releaseLocal(sessionId, token);
            log.warn("流式会话占位 Redis 校验失败 sessionId={}: {}", sessionId, e.getMessage());
            throw new ServiceException("流式会话占用校验失败，请稍后重试",
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        if (!acquired) {
            releaseLocal(sessionId, token);
            throw new ServiceException("当前会话正在生成回复，请稍候", HttpStatus.CONFLICT.value());
        }
        return new Lease(this, sessionId, token);
    }

    private boolean reserveLocal(String sessionId, String token) {
        long expireAt = System.currentTimeMillis() + TTL_MS;
        for (; ; ) {
            LocalEntry existing = active.putIfAbsent(sessionId, new LocalEntry(token, expireAt));
            if (existing == null) {
                return true;
            }
            if (existing.expireAt() > System.currentTimeMillis()) {
                return false;
            }
            active.remove(sessionId, existing);
        }
    }

    private void releaseLocal(String sessionId, String token) {
        active.computeIfPresent(sessionId, (k, v) -> token.equals(v.token()) ? null : v);
    }

    private void release(String sessionId, String token) {
        if (sessionId == null || token == null) {
            return;
        }
        releaseLocal(sessionId, token);
        try {
            RScript script = redissonClient.getScript(StringCodec.INSTANCE);
            script.eval(RScript.Mode.READ_WRITE, RELEASE_SCRIPT, RScript.ReturnType.INTEGER,
                    List.of((Object) (KEY_PREFIX + sessionId)), token);
        } catch (Exception e) {
            log.warn("流式会话占位释放失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    private record LocalEntry(String token, long expireAt) {
    }

    /** 会话占位租约：release 幂等，按 token 比较释放 Redis 与本地占位 */
    public static final class Lease implements AutoCloseable {

        private final SseStreamRegistry registry;
        private final String sessionId;
        private final String token;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(SseStreamRegistry registry, String sessionId, String token) {
            this.registry = registry;
            this.sessionId = sessionId;
            this.token = token;
        }

        public String getToken() {
            return token;
        }

        public boolean isReleased() {
            return released.get();
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                registry.release(sessionId, token);
            }
        }

        @Override
        public void close() {
            release();
        }
    }
}
