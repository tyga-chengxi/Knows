package com.ruoyi.knows.turn;

import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M2 跨进程回合取消信号总线（基于指向 redis-core 的 Redisson Pub/Sub）。
 *
 * <p>API 实例收到 {@code POST /knows/turns/{turnId}/cancel} 后发布取消信号，
 * 持有该回合执行权的 Worker 实例实时收到并中止上游流。</p>
 */
@Component
public class TurnCancelSignalBus {

    private static final Logger log = LoggerFactory.getLogger(TurnCancelSignalBus.class);

    private final RedissonClient redissonClient;

    public TurnCancelSignalBus(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    public static String channelName(Long turnId) {
        return "channel:turn:cancel:" + turnId;
    }

    /** 向指定回合发布取消信号（失败不影响 DB cancel_requested=1 兜底） */
    public void publishCancel(Long turnId) {
        if (turnId == null || redissonClient == null) {
            return;
        }
        try {
            RTopic topic = redissonClient.getTopic(channelName(turnId));
            topic.publish("cancel");
        } catch (Exception e) {
            log.warn("发布回合取消信号失败 turnId={}: {}", turnId, e.getMessage());
        }
    }

    /** 订阅指定回合的取消信号，返回需在执行结束关闭的句柄 */
    public AutoCloseable subscribe(Long turnId, Runnable onCancel) {
        if (turnId == null || onCancel == null || redissonClient == null) {
            return () -> {
            };
        }
        try {
            RTopic topic = redissonClient.getTopic(channelName(turnId));
            AtomicBoolean triggered = new AtomicBoolean(false);
            int listenerId = topic.addListener(String.class, (channel, msg) -> {
                if (triggered.compareAndSet(false, true)) {
                    onCancel.run();
                }
            });
            return () -> {
                try {
                    topic.removeListener(listenerId);
                } catch (Exception ignored) {
                    // 关闭监听忽略异常
                }
            };
        } catch (Exception e) {
            log.warn("订阅回合取消信号失败（仍由 DB cancel_requested 兜底）turnId={}: {}", turnId, e.getMessage());
            return () -> {
            };
        }
    }
}
