package com.ruoyi.knows.queue;

import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.mapper.KnowsTaskAttemptMapper;
import com.ruoyi.knows.mapper.KnowsTaskMapper;
import com.ruoyi.knows.observability.KnowsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * M1 Redis Streams 任务消费者：XREADGROUP 单步处理、租约 CAS 领取、尝试审计、
 * 心跳续租、退避重试 / DLQ 终态与 XACK。数据库状态为真源，重复投递由 CAS 吸收。
 */
@Component
public class TaskStreamConsumer {
    private static final Logger log = LoggerFactory.getLogger(TaskStreamConsumer.class);
    private static final long RETRY_SLEEP_MS = 1000L;
    private final StringRedisTemplate coreTemplate;
    private final KnowsQueueConfig config;
    private final TaskEnvelopeCodec codec;
    private final KnowsTaskMapper taskMapper;
    private final KnowsTaskAttemptMapper attemptMapper;
    private final TaskHandlerRegistry registry;
    private final TaskBackoffPolicy backoffPolicy;
    private final TaskLeaseHeartbeat heartbeat;
    private final TransactionTemplate transactionTemplate;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;
    public TaskStreamConsumer(@Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                              KnowsQueueConfig config, TaskEnvelopeCodec codec,
                              KnowsTaskMapper taskMapper, KnowsTaskAttemptMapper attemptMapper,
                              TaskHandlerRegistry registry, TaskBackoffPolicy backoffPolicy,
                              TaskLeaseHeartbeat heartbeat, PlatformTransactionManager transactionManager) {
        this.coreTemplate = coreTemplate;
        this.config = config;
        this.codec = codec;
        this.taskMapper = taskMapper;
        this.attemptMapper = attemptMapper;
        this.registry = registry;
        this.backoffPolicy = backoffPolicy;
        this.heartbeat = heartbeat;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    public void pollLoop(TaskStream stream) {
        pollLoop(stream, () -> !Thread.currentThread().isInterrupted());
    }
    public void pollLoop(TaskStream stream, BooleanSupplier keepRunning) {
        if (stream == null) {
            throw new IllegalArgumentException("任务流不能为空");
        }
        String streamKey = stream.streamKey();
        boolean groupReady = false;
        while (keepRunning != null && keepRunning.getAsBoolean()) {
            try {
                if (!groupReady) {
                    ensureGroup(streamKey);
                    groupReady = true;
                }
                int batch = Math.max(1, config.getBatchSize());
                long blockMs = Math.max(0L, config.getBlockMs());
                List<MapRecord<String, Object, Object>> records = coreTemplate.opsForStream().read(
                        Consumer.from(groupName(), consumerName()),
                        StreamReadOptions.empty().count(batch).block(Duration.ofMillis(blockMs)),
                        StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
                if (records != null) {
                    for (MapRecord<String, Object, Object> record : records) {
                        if (!keepRunning.getAsBoolean()) {
                            break;
                        }
                        handleMessage(stream, record);
                    }
                }
            } catch (Exception e) {
                groupReady = false;
                if (!keepRunning.getAsBoolean()) {
                    break;
                }
                log.warn("队列消费循环异常，稍后重试: stream={}, err={}", streamKey, e.toString());
                if (!TaskQueueSupport.sleepQuietly(RETRY_SLEEP_MS)) {
                    break;
                }
            }
        }
    }

    /** 单条消息处理入口（pollLoop 与 TaskRecovery pending 转移共用） */
    public void handleMessage(TaskStream stream, MapRecord<String, Object, Object> record) {
        if (stream == null || record == null) {
            return;
        }
        String recordId = record.getId() == null ? null : record.getId().getValue();
        Map<String, String> rawFields = TaskQueueSupport.toFieldMap(record);
        TaskEnvelope envelope;
        try {
            envelope = codec.decode(rawFields);
        } catch (TaskPermanentException e) {
            log.error("任务消息信封畸形，投递 DLQ 并确认: stream={}, recordId={}, err={}",
                    stream.streamKey(), recordId, TaskQueueSupport.summarize(e));
            TaskQueueSupport.sendDlqBestEffort(coreTemplate, stream, rawFields, e);
            acknowledge(stream.streamKey(), recordId);
            return;
        }
        Long taskId = envelope.taskId();
        String traceId = TaskQueueSupport.resolveTraceId(envelope, null);
        try {
            KnowsTask task = taskMapper.selectById(taskId);
            if (task == null || TaskQueueSupport.isTerminal(task)) {
                acknowledge(stream.streamKey(), recordId);
                return;
            }
            KnowsTask claimed = claimAndStartAttempt(taskId, traceId);
            if (claimed == null) {
                KnowsTask latest = taskMapper.selectById(taskId);
                if (latest == null || TaskQueueSupport.isTerminal(latest)) {
                    acknowledge(stream.streamKey(), recordId);
                } else {
                    log.info("任务租约仍被占用或待恢复，保留消息未确认: taskId={}, recordId={}", taskId, recordId);
                }
                return;
            }
            int attemptNo = claimed.getAttemptCount() == null ? 1 : claimed.getAttemptCount();
            executeClaimed(stream, recordId, claimed, attemptNo, traceId);
        } catch (Exception e) {
            log.error("任务消息处理异常，保留消息未确认: stream={}, recordId={}, taskId={}, err={}",
                    stream.streamKey(), recordId, taskId, TaskQueueSupport.summarize(e));
        }
    }

    private KnowsTask claimAndStartAttempt(Long taskId, String traceId) {
        Date now = new Date();
        Date leaseUntil = new Date(now.getTime() + leaseTtlMs());
        return transactionTemplate.execute(status -> {
            int updated = taskMapper.claimLease(taskId, workerName(), leaseUntil, now);
            if (updated != 1) {
                return null;
            }
            KnowsTask claimed = taskMapper.selectById(taskId);
            if (claimed == null) {
                return null;
            }
            int attemptNo = claimed.getAttemptCount() == null ? 1 : claimed.getAttemptCount();
            if (attemptNo > 1) {
                attemptMapper.markFinished(taskId, attemptNo - 1, "FAILED", "租约过期被其他worker接管", now);
            }
            attemptMapper.insertStart(taskId, attemptNo, workerName(), now, traceId);
            return claimed;
        });
    }

    private void executeClaimed(TaskStream stream, String recordId, KnowsTask task, int attemptNo, String traceId) {
        TaskContext ctx = TaskQueueSupport.buildContext(task, attemptNo, traceId, workerName(),
                () -> {
                    KnowsTask current = taskMapper.selectById(task.getTaskId());
                    return current == null || TaskStatus.CANCELLED.name().equals(current.getStatus());
                });
        TaskHandler handler = null;
        String previousTrace = MDC.get(TraceIds.MDC_KEY);
        String previousTaskId = MDC.get("taskId");
        MDC.put(TraceIds.MDC_KEY, traceId);
        MDC.put("taskId", String.valueOf(task.getTaskId()));
        try (TaskLeaseHeartbeat.LeaseHandle lease =
                     heartbeat.start(task.getTaskId(), workerName(), leaseTtlMs())) {
            try {
                handler = registry.require(task.getTaskType());
                handler.handle(ctx);
                if (lease.isLost()) {
                    log.warn("任务租约已丢失，跳过成功状态写入: taskId={}, attemptNo={}", task.getTaskId(), attemptNo);
                    return;
                }
                if (finishSuccess(task, attemptNo)) {
                    metrics.recordQueueTask(stream.name(), task.getTaskType(), "succeeded");
                    acknowledge(stream.streamKey(), recordId);
                } else {
                    log.warn("任务成功状态写入未命中租约 CAS: taskId={}, attemptNo={}", task.getTaskId(), attemptNo);
                }
            } catch (Exception ex) {
                if (lease.isLost()) {
                    log.warn("任务租约已丢失，跳过失败状态写入: taskId={}, attemptNo={}, err={}",
                            task.getTaskId(), attemptNo, TaskQueueSupport.summarize(ex));
                    return;
                }
                handleFailure(stream, recordId, task, attemptNo, traceId, ctx, handler, ex);
            }
        } finally {
            TaskQueueSupport.restoreMdc(previousTrace, previousTaskId);
        }
    }

    private boolean finishSuccess(KnowsTask task, int attemptNo) {
        Date now = new Date();
        Boolean saved = transactionTemplate.execute(status -> {
            int updated = taskMapper.transitionRunning(task.getTaskId(), workerName(),
                    TaskStatus.SUCCEEDED.name(), null, null, now, null);
            if (updated == 1) {
                attemptMapper.markFinished(task.getTaskId(), attemptNo, "SUCCEEDED", null, now);
            }
            return updated == 1;
        });
        return Boolean.TRUE.equals(saved);
    }

    private void handleFailure(TaskStream stream, String recordId, KnowsTask task, int attemptNo,
                               String traceId, TaskContext ctx, TaskHandler handler, Exception ex) {
        String error = TaskQueueSupport.summarize(ex);
        Date now = new Date();
        int maxAttempts = task.getMaxAttempts() == null ? TaskTypes.DEFAULT_MAX_ATTEMPTS : task.getMaxAttempts();
        boolean permanent = ex instanceof TaskPermanentException;
        if (!permanent && backoffPolicy.shouldRetry(attemptNo, maxAttempts)) {
            Date nextVisibleAt = new Date(now.getTime() + backoffPolicy.nextDelay(attemptNo).toMillis());
            Boolean saved = transactionTemplate.execute(status -> {
                int updated = taskMapper.transitionRunning(task.getTaskId(), workerName(),
                        TaskStatus.RETRY_WAIT.name(), nextVisibleAt, null, now, error);
                if (updated == 1) {
                    attemptMapper.markFinished(task.getTaskId(), attemptNo, "FAILED", error, now);
                }
                return updated == 1;
            });
            if (Boolean.TRUE.equals(saved)) {
                metrics.recordQueueTask(stream.name(), task.getTaskType(), "retried");
                log.warn("任务执行失败转 RETRY_WAIT: taskId={}, attemptNo={}/{}, err={}",
                        task.getTaskId(), attemptNo, maxAttempts, error);
                acknowledge(stream.streamKey(), recordId);
            } else {
                log.warn("任务转 RETRY_WAIT 未命中租约 CAS: taskId={}, attemptNo={}", task.getTaskId(), attemptNo);
            }
            return;
        }
        Boolean saved = transactionTemplate.execute(status -> {
            int updated = taskMapper.transitionRunning(task.getTaskId(), workerName(),
                    TaskStatus.FAILED.name(), null, now, now, error);
            if (updated == 1) {
                attemptMapper.markFinished(task.getTaskId(), attemptNo, "FAILED", error, now);
            }
            return updated == 1;
        });
        if (!Boolean.TRUE.equals(saved)) {
            log.warn("任务转 FAILED 未命中租约 CAS: taskId={}, attemptNo={}", task.getTaskId(), attemptNo);
            return;
        }
        log.error("任务进入 DLQ: taskId={}, taskType={}, attemptNo={}/{}, permanent={}, err={}",
                task.getTaskId(), task.getTaskType(), attemptNo, maxAttempts, permanent, error);
        metrics.recordQueueTask(stream.name(), task.getTaskType(), "dlq");
        TaskEnvelope dlqEnvelope = new TaskEnvelope(task.getTaskId(), task.getTaskKey(),
                task.getTaskType(), traceId, attemptNo);
        TaskQueueSupport.sendDlqBestEffort(coreTemplate, stream, codec.toStreamFields(dlqEnvelope), ex);
        if (handler != null) {
            try {
                handler.onTerminalFailure(ctx, ex);
            } catch (Exception callbackError) {
                log.error("任务终态补偿回调失败: taskId={}, err={}",
                        task.getTaskId(), TaskQueueSupport.summarize(callbackError));
            }
        }
        acknowledge(stream.streamKey(), recordId);
    }
    private void ensureGroup(String streamKey) {
        TaskQueueSupport.ensureGroup(coreTemplate, streamKey, groupName());
    }

    private void acknowledge(String streamKey, String recordId) {
        TaskQueueSupport.acknowledge(coreTemplate, streamKey, groupName(), recordId);
    }
    private String groupName() { return TaskQueueSupport.groupName(config); }
    private String consumerName() { return TaskQueueSupport.consumerName(config); }
    private String workerName() { return consumerName(); }
    private long leaseTtlMs() { return TaskQueueSupport.leaseTtlMs(config); }
}
