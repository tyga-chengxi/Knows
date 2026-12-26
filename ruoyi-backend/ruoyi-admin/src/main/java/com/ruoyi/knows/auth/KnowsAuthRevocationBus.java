package com.ruoyi.knows.auth;

import com.alibaba.fastjson2.JSON;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * M3 跨进程会话撤销广播总线（基于指向 redis-core 的 Redisson Pub/Sub {@value #CHANNEL}）。
 *
 * <p>登出、踢下线、全部下线或改密触发撤销后，立即广播至全部 API 实例，
 * 由 {@code TurnService} 主动向被撤销用户的活跃 SSE 发送 {@code AUTH_SESSION_REVOKED} 并关闭流。</p>
 */
@Component
public class KnowsAuthRevocationBus {

    private static final Logger log = LoggerFactory.getLogger(KnowsAuthRevocationBus.class);
    public static final String CHANNEL = "knows:auth:revoke";

    private final RedissonClient redissonClient;
    private final List<Consumer<RevocationEvent>> localListeners = new CopyOnWriteArrayList<>();

    @Autowired
    public KnowsAuthRevocationBus(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    /** 广播会话撤销事件（sessionId 为 null 表示该用户全量撤销） */
    public void publish(Long userId, String sessionId, String reason) {
        if (userId == null) {
            return;
        }
        RevocationEvent event = new RevocationEvent(
                userId, sessionId, reason == null ? "revoked" : reason, System.currentTimeMillis());
        if (redissonClient != null) {
            try {
                RTopic topic = redissonClient.getTopic(CHANNEL);
                topic.publish(JSON.toJSONString(event));
                return;
            } catch (Exception e) {
                log.warn("发布会话撤销广播失败（回落本机监听通知）userId={} sid={}: {}",
                        userId, sessionId, e.getMessage());
            }
        }
        dispatchLocal(event);
    }

    /** 订阅会话撤销事件，返回关闭句柄 */
    public AutoCloseable subscribe(Consumer<RevocationEvent> listener) {
        if (listener == null) {
            return () -> {
            };
        }
        localListeners.add(listener);
        if (redissonClient == null) {
            return () -> localListeners.remove(listener);
        }
        try {
            RTopic topic = redissonClient.getTopic(CHANNEL);
            int listenerId = topic.addListener(String.class, (channel, payload) -> {
                try {
                    RevocationEvent event = JSON.parseObject(payload, RevocationEvent.class);
                    if (event != null) {
                        listener.accept(event);
                    }
                } catch (Exception e) {
                    log.warn("解析会话撤销广播失败: {}", e.getMessage());
                }
            });
            return () -> {
                localListeners.remove(listener);
                try {
                    topic.removeListener(listenerId);
                } catch (Exception ignored) {
                    // 关闭监听忽略
                }
            };
        } catch (Exception e) {
            log.warn("订阅会话撤销广播失败（仅保留本机监听）: {}", e.getMessage());
            return () -> localListeners.remove(listener);
        }
    }

    private void dispatchLocal(RevocationEvent event) {
        for (Consumer<RevocationEvent> listener : localListeners) {
            try {
                listener.accept(event);
            } catch (Exception e) {
                log.warn("执行本机会话撤销监听失败: {}", e.getMessage());
            }
        }
    }

    public record RevocationEvent(
            Long userId,
            String sessionId,
            String reason,
            long timestampMs
    ) {
    }
}
