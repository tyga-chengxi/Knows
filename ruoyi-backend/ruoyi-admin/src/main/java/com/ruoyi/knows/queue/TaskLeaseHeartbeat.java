package com.ruoyi.knows.queue;

import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.mapper.KnowsTaskMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M1 任务租约心跳：长任务执行期间按 min(renewInterval, leaseTtl/3) 续租；
 * 续租 CAS 返回 0 或异常时标记租约丢失，消费者据此放弃后续状态写入。
 */
@Component
public class TaskLeaseHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(TaskLeaseHeartbeat.class);

    private final KnowsTaskMapper taskMapper;
    private final KnowsQueueConfig config;

    public TaskLeaseHeartbeat(KnowsTaskMapper taskMapper, KnowsQueueConfig config) {
        this.taskMapper = taskMapper;
        this.config = config;
    }

    public LeaseHandle start(Long taskId, String workerId, long leaseTtlMs) {
        long ttl = Math.max(1000L, leaseTtlMs);
        long configuredRenew = 30000L;
        if (config != null && config.getLease() != null && config.getLease().getRenewIntervalMs() > 0) {
            configuredRenew = config.getLease().getRenewIntervalMs();
        }
        long interval = Math.max(1000L, Math.min(configuredRenew, ttl / 3L));
        return new LeaseHandle(taskId, workerId, ttl, interval);
    }

    /** 单次任务执行对应的租约句柄，实现 AutoCloseable 便于 try-with-resources 释放 */
    public final class LeaseHandle implements AutoCloseable {

        private final Long taskId;
        private final String workerId;
        private final long leaseTtlMs;
        private final AtomicBoolean lost = new AtomicBoolean(false);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final ScheduledExecutorService scheduler;
        private final ScheduledFuture<?> future;

        private LeaseHandle(Long taskId, String workerId, long leaseTtlMs, long intervalMs) {
            this.taskId = taskId;
            this.workerId = workerId;
            this.leaseTtlMs = leaseTtlMs;
            this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "knows-lease-" + taskId);
                thread.setDaemon(true);
                return thread;
            });
            this.future = scheduler.scheduleAtFixedRate(this::renew, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
        }

        private void renew() {
            if (lost.get() || closed.get()) {
                return;
            }
            try {
                Date leaseUntil = new Date(System.currentTimeMillis() + leaseTtlMs);
                int updated = taskMapper.extendLease(taskId, workerId, leaseUntil);
                if (updated != 1) {
                    lost.set(true);
                    log.warn("任务租约续租未命中（可能已过期/被接管）: taskId={}, workerId={}", taskId, workerId);
                    future.cancel(false);
                }
            } catch (Exception e) {
                lost.set(true);
                log.warn("任务租约续租异常，标记租约丢失: taskId={}, workerId={}, err={}", taskId, workerId, e.toString());
                future.cancel(false);
            }
        }

        public boolean isLost() {
            return lost.get();
        }

        public Long taskId() {
            return taskId;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                future.cancel(false);
                scheduler.shutdownNow();
            }
        }
    }
}
