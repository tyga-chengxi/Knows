package com.ruoyi.knows.turn;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.observability.KnowsMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * M2 API 实例级与单用户 SSE 订阅并发上限守卫，超限返回 HTTP 429。
 */
@Component
public class TurnSseSubscriptionLimiter {

    private final KnowsTurnConfig config;
    private final AtomicInteger instanceCount = new AtomicInteger(0);
    private final ConcurrentHashMap<Long, AtomicInteger> userCounts = new ConcurrentHashMap<>();
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public TurnSseSubscriptionLimiter(KnowsTurnConfig config) {
        this.config = config;
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    public Lease acquire(Long userId) {
        int maxInstance = config == null ? 300 : Math.max(1, config.getMaxSsePerInstance());
        int maxUser = config == null ? 3 : Math.max(1, config.getMaxSsePerUser());

        int currentInstance = instanceCount.incrementAndGet();
        if (currentInstance > maxInstance) {
            instanceCount.decrementAndGet();
            metrics.recordSseEvent("limit_rejected");
            throw new ServiceException("当前在线流式连接过多，请稍后重试", 429);
        }
        AtomicInteger userCounter = null;
        if (userId != null) {
            userCounter = userCounts.computeIfAbsent(userId, k -> new AtomicInteger(0));
            int currentUser = userCounter.incrementAndGet();
            if (currentUser > maxUser) {
                userCounter.decrementAndGet();
                instanceCount.decrementAndGet();
                metrics.recordSseEvent("limit_rejected");
                throw new ServiceException("您同时打开的流式连接数已达上限，请关闭多余标签后重试", 429);
            }
        }
        return new Lease(instanceCount, userCounts, userId, userCounter);
    }

    public int activeInstanceCount() {
        return instanceCount.get();
    }

    public static final class Lease implements AutoCloseable {
        private final AtomicInteger instanceCount;
        private final ConcurrentHashMap<Long, AtomicInteger> userCounts;
        private final Long userId;
        private final AtomicInteger userCounter;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(AtomicInteger instanceCount, ConcurrentHashMap<Long, AtomicInteger> userCounts,
                      Long userId, AtomicInteger userCounter) {
            this.instanceCount = instanceCount;
            this.userCounts = userCounts;
            this.userId = userId;
            this.userCounter = userCounter;
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                instanceCount.decrementAndGet();
                if (userCounter != null && userId != null) {
                    int remain = userCounter.decrementAndGet();
                    if (remain <= 0) {
                        userCounts.remove(userId, userCounter);
                    }
                }
            }
        }
    }
}
