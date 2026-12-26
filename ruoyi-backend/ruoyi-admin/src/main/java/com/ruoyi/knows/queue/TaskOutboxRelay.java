package com.ruoyi.knows.queue;

import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.mapper.KnowsTaskOutboxMapper;
import com.ruoyi.knows.observability.KnowsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Date;
import java.util.List;

/**
 * M1 Outbox Relay：事务内用 FOR UPDATE SKIP LOCKED 锁批 NEW 行，逐条 XADD 到 Redis Stream；
 * 成功后标记 PUBLISHED，失败按退避更新 available_at，达到 maxRetries 标记 FAILED 并告警。
 */
@Component
public class TaskOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(TaskOutboxRelay.class);
    private static final int ERROR_MAX_LENGTH = 500;

    private final KnowsTaskOutboxMapper outboxMapper;
    private final StringRedisTemplate coreTemplate;
    private final TaskEnvelopeCodec codec;
    private final KnowsQueueConfig config;
    private final TaskBackoffPolicy backoffPolicy;
    private final TransactionTemplate transactionTemplate;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public TaskOutboxRelay(KnowsTaskOutboxMapper outboxMapper,
                           @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                           TaskEnvelopeCodec codec,
                           KnowsQueueConfig config,
                           TaskBackoffPolicy backoffPolicy,
                           PlatformTransactionManager transactionManager) {
        this.outboxMapper = outboxMapper;
        this.coreTemplate = coreTemplate;
        this.codec = codec;
        this.config = config;
        this.backoffPolicy = backoffPolicy;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    public int relayOnce() {
        Integer published = transactionTemplate.execute(status -> doRelay());
        return published == null ? 0 : published;
    }

    private int doRelay() {
        int batchSize = Math.max(1, config.getRelay().getBatchSize());
        Date now = new Date();
        List<KnowsTaskOutbox> pending = outboxMapper.selectPendingForUpdate(batchSize, now);
        if (pending == null || pending.isEmpty()) {
            return 0;
        }
        int published = 0;
        for (KnowsTaskOutbox outbox : pending) {
            int retryCount = outbox.getRetryCount() == null ? 0 : outbox.getRetryCount();
            String previousTrace = MDC.get(TraceIds.MDC_KEY);
            String previousTaskId = MDC.get("taskId");
            if (outbox.getTaskId() != null) {
                MDC.put("taskId", String.valueOf(outbox.getTaskId()));
            }
            try {
                TaskEnvelope envelope = codec.decode(outbox.getPayload());
                MDC.put(TraceIds.MDC_KEY, TaskQueueSupport.resolveTraceId(envelope, null));
                coreTemplate.opsForStream().add(outbox.getStreamKey(), codec.toStreamFields(envelope));
                outboxMapper.markPublished(outbox.getOutboxId(), new Date());
                metrics.recordQueueTask(outbox.getStreamKey(), "outbox", "published");
                published++;
            } catch (Exception e) {
                String error = summarize(e);
                int nextRetry = retryCount + 1;
                int maxRetries = Math.max(1, config.getRelay().getMaxRetries());
                if (nextRetry >= maxRetries) {
                    outboxMapper.markFailed(outbox.getOutboxId(), nextRetry, error);
                    metrics.recordQueueTask(outbox.getStreamKey(), "outbox", "failed");
                    log.error("Outbox 投递失败达到上限，标记 FAILED: outboxId={}, taskId={}, stream={}, retryCount={}, err={}",
                            outbox.getOutboxId(), outbox.getTaskId(), outbox.getStreamKey(), nextRetry, error);
                } else {
                    Date availableAt = new Date(System.currentTimeMillis() + relayRetryDelayMs(nextRetry));
                    outboxMapper.markRetry(outbox.getOutboxId(), nextRetry, availableAt, error);
                    log.warn("Outbox 投递失败，退避重试: outboxId={}, taskId={}, stream={}, retryCount={}, err={}",
                            outbox.getOutboxId(), outbox.getTaskId(), outbox.getStreamKey(), nextRetry, error);
                }
            } finally {
                TaskQueueSupport.restoreMdc(previousTrace, previousTaskId);
            }
        }
        if (published > 0) {
            log.info("Outbox Relay 本轮发布 {} 条消息", published);
        }
        return published;
    }

    private long relayRetryDelayMs(int retryCount) {
        long base = Math.max(1L, config.getRelay().getRetryDelayMs());
        int exponent = Math.min(Math.max(0, retryCount - 1), 20);
        long delay = base * (1L << exponent);
        long maxDelay = backoffPolicy == null ? TaskBackoffPolicy.DEFAULT_MAX_DELAY_MS : backoffPolicy.getMaxDelayMs();
        return Math.min(delay, Math.max(1L, maxDelay));
    }

    private static String summarize(Throwable error) {
        if (error == null) {
            return "";
        }
        String message = error.getMessage();
        String raw = error.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
        String flat = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return flat.length() <= ERROR_MAX_LENGTH ? flat : flat.substring(0, ERROR_MAX_LENGTH);
    }
}
