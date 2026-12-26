package com.ruoyi.knows.queue;

import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.mapper.KnowsTaskAttemptMapper;
import com.ruoyi.knows.mapper.KnowsTaskMapper;
import com.ruoyi.knows.mapper.KnowsTaskOutboxMapper;
import com.ruoyi.knows.observability.KnowsMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M1 任务恢复：到期 RETRY_WAIT 重投、RUNNING 过期租约恢复/终态 DLQ、
 * pending 消息经 XPENDING + XCLAIM 转移交消费者按租约 CAS 幂等处理。
 */
@Component
public class TaskRecovery {

    private static final Logger log = LoggerFactory.getLogger(TaskRecovery.class);

    private final KnowsTaskMapper taskMapper;
    private final KnowsTaskOutboxMapper outboxMapper;
    private final KnowsTaskAttemptMapper attemptMapper;
    private final TaskEnvelopeCodec codec;
    private final TaskStreamConsumer consumer;
    private final TaskHandlerRegistry registry;
    private final StringRedisTemplate coreTemplate;
    private final KnowsQueueConfig config;
    private final TransactionTemplate transactionTemplate;
    private KnowsMetrics metrics = KnowsMetrics.NOOP;

    public TaskRecovery(KnowsTaskMapper taskMapper, KnowsTaskOutboxMapper outboxMapper,
                        KnowsTaskAttemptMapper attemptMapper, TaskEnvelopeCodec codec,
                        TaskStreamConsumer consumer, TaskHandlerRegistry registry,
                        @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                        KnowsQueueConfig config, PlatformTransactionManager transactionManager) {
        this.taskMapper = taskMapper;
        this.outboxMapper = outboxMapper;
        this.attemptMapper = attemptMapper;
        this.codec = codec;
        this.consumer = consumer;
        this.registry = registry;
        this.coreTemplate = coreTemplate;
        this.config = config;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Autowired(required = false)
    public void setMetrics(KnowsMetrics metrics) {
        this.metrics = metrics == null ? KnowsMetrics.NOOP : metrics;
    }

    public int recoverOnce() {
        RecoveryBatch batch = null;
        try {
            batch = transactionTemplate.execute(status -> recoverInTransaction());
        } catch (Exception e) {
            log.error("任务恢复事务失败，跳过本轮 DB 恢复: {}", e.toString());
        }
        int recovered = batch == null ? 0 : batch.recovered();
        if (batch != null) {
            for (TerminalTask terminal : batch.terminals()) {
                notifyTerminal(terminal);
            }
            if (recovered > 0) {
                log.info("任务恢复完成: requeuedOrTerminal={}", recovered);
            }
        }
        try {
            reclaimPending();
        } catch (Exception e) {
            log.warn("Pending 消息回收失败: {}", e.toString());
        }
        return recovered;
    }

    private RecoveryBatch recoverInTransaction() {
        Date now = new Date();
        int limit = Math.max(1, config.getRecovery().getBatchSize());
        int recovered = 0;
        List<TerminalTask> terminals = new ArrayList<>();

        List<KnowsTask> dueRetry = taskMapper.selectDueRetry(limit, now);
        if (dueRetry != null) {
            for (KnowsTask task : dueRetry) {
                if (taskMapper.resetToQueued(task.getTaskId()) != 1) {
                    continue;
                }
                insertRetryOutbox(task, now);
                recovered++;
                log.info("到期重试任务重投: taskId={}, attemptCount={}, maxAttempts={}",
                        task.getTaskId(), task.getAttemptCount(), task.getMaxAttempts());
            }
        }

        List<KnowsTask> expired = taskMapper.selectExpiredLeases(limit, now);
        if (expired != null) {
            for (KnowsTask task : expired) {
                int attemptCount = task.getAttemptCount() == null ? 0 : task.getAttemptCount();
                int maxAttempts = task.getMaxAttempts() == null
                        ? TaskTypes.DEFAULT_MAX_ATTEMPTS : task.getMaxAttempts();
                int attemptNo = Math.max(1, attemptCount);
                String error = TaskQueueSupport.summarize("租约过期未续租");
                if (attemptCount >= maxAttempts) {
                    if (taskMapper.markFailedFromRunning(task.getTaskId(), now, error) != 1) {
                        continue;
                    }
                    attemptMapper.markFinished(task.getTaskId(), attemptNo, "FAILED", error, now);
                    recovered++;
                    terminals.add(toTerminalTask(task, attemptNo, error));
                    metrics.recordQueueTask(task.getStreamKey(), task.getTaskType(), "dlq");
                    log.error("任务租约过期且尝试耗尽转 DLQ: taskId={}, attemptCount={}/{}",
                            task.getTaskId(), attemptCount, maxAttempts);
                } else {
                    if (taskMapper.resetToQueued(task.getTaskId()) != 1) {
                        continue;
                    }
                    attemptMapper.markFinished(task.getTaskId(), attemptNo, "FAILED", error, now);
                    insertRetryOutbox(task, now);
                    recovered++;
                    metrics.recordQueueTask(task.getStreamKey(), task.getTaskType(), "recovered");
                    log.warn("任务租约过期恢复重投: taskId={}, attemptCount={}/{}",
                            task.getTaskId(), attemptCount, maxAttempts);
                }
            }
        }
        return new RecoveryBatch(recovered, terminals);
    }

    private void insertRetryOutbox(KnowsTask task, Date now) {
        int nextAttemptNo = (task.getAttemptCount() == null ? 0 : task.getAttemptCount()) + 1;
        TaskEnvelope envelope = new TaskEnvelope(task.getTaskId(), task.getTaskKey(),
                task.getTaskType(), task.getTraceId(), nextAttemptNo);
        KnowsTaskOutbox outbox = new KnowsTaskOutbox();
        outbox.setTaskId(task.getTaskId());
        outbox.setTaskKey(task.getTaskKey());
        outbox.setStreamKey(task.getStreamKey());
        outbox.setEventType("RETRY");
        outbox.setPayload(codec.encode(envelope));
        outbox.setStatus("NEW");
        outbox.setRetryCount(0);
        outbox.setAvailableAt(now);
        outboxMapper.insert(outbox);
    }

    private TerminalTask toTerminalTask(KnowsTask task, int attemptNo, String error) {
        String traceId = TaskQueueSupport.resolveTraceId(
                new TaskEnvelope(task.getTaskId(), task.getTaskKey(), task.getTaskType(),
                        task.getTraceId(), attemptNo), task);
        TaskStream stream = null;
        try {
            stream = TaskStream.fromStreamKey(task.getStreamKey());
        } catch (IllegalArgumentException ignored) {
            // 流键非法时仅回调业务终态，不投递 DLQ Stream
        }
        TaskContext context = TaskContext.builder()
                .taskId(task.getTaskId())
                .taskKey(task.getTaskKey())
                .taskType(task.getTaskType())
                .stream(stream)
                .bizType(task.getBizType())
                .bizId(task.getBizId())
                .userId(task.getUserId())
                .payload(task.getPayload())
                .traceId(traceId)
                .attemptCount(attemptNo)
                .maxAttempts(task.getMaxAttempts() == null
                        ? TaskTypes.DEFAULT_MAX_ATTEMPTS : task.getMaxAttempts())
                .workerId("recovery")
                .build();
        return new TerminalTask(task, stream, traceId, attemptNo, error, context);
    }

    private void notifyTerminal(TerminalTask terminal) {
        KnowsTask task = terminal.task();
        if (terminal.stream() != null) {
            TaskEnvelope envelope = new TaskEnvelope(task.getTaskId(), task.getTaskKey(),
                    task.getTaskType(), terminal.traceId(), terminal.attemptNo());
            sendDlqBestEffort(terminal.stream(), codec.toStreamFields(envelope), terminal.error());
        }
        registry.find(task.getTaskType()).ifPresent(handler -> {
            try {
                handler.onTerminalFailure(terminal.context(), new TaskRetryableException(terminal.error()));
            } catch (Exception e) {
                log.error("任务终态补偿回调失败: taskId={}, err={}",
                        task.getTaskId(), TaskQueueSupport.summarize(e));
            }
        });
    }

    private void sendDlqBestEffort(TaskStream stream, Map<String, String> fields, String error) {
        try {
            Map<String, String> body = new LinkedHashMap<>(fields);
            body.put("error", TaskQueueSupport.summarize(error));
            body.put("dlqAt", String.valueOf(System.currentTimeMillis()));
            coreTemplate.opsForStream().add(stream.dlqStreamKey(), body);
        } catch (Exception e) {
            log.error("DLQ 投递失败（数据库状态为真源）: dlq={}, err={}",
                    stream.dlqStreamKey(), e.toString());
        }
    }

    private void reclaimPending() {
        int batchSize = Math.max(1, config.getRecovery().getBatchSize());
        long minIdleMs = Math.max(0L, config.getRecovery().getPendingMinIdleMs());
        String group = TaskQueueSupport.groupName(config);
        String consumerName = TaskQueueSupport.consumerName(config);
        for (TaskStream stream : TaskStream.values()) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                PendingMessages pending = coreTemplate.opsForStream().pending(
                        stream.streamKey(), group, Range.unbounded(), batchSize);
                if (pending == null || pending.isEmpty()) {
                    continue;
                }
                List<RecordId> ids = new ArrayList<>();
                for (PendingMessage message : pending) {
                    Duration idle = message.getElapsedTimeSinceLastDelivery();
                    if (idle != null && idle.toMillis() >= minIdleMs) {
                        ids.add(message.getId());
                    }
                }
                if (ids.isEmpty()) {
                    continue;
                }
                List<MapRecord<String, Object, Object>> claimed = coreTemplate.opsForStream().claim(
                        stream.streamKey(), group, consumerName, Duration.ofMillis(minIdleMs),
                        ids.toArray(new RecordId[0]));
                if (claimed == null || claimed.isEmpty()) {
                    continue;
                }
                log.info("Pending 消息转移处理: stream={}, claimed={}", stream.streamKey(), claimed.size());
                for (MapRecord<String, Object, Object> record : claimed) {
                    consumer.handleMessage(stream, record);
                }
            } catch (Exception e) {
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
                if (TaskQueueSupport.isNoGroup(e)) {
                    log.debug("Stream 或消费组尚未初始化，跳过 Pending 回收: stream={}, group={}",
                            stream.streamKey(), group);
                    continue;
                }
                log.warn("Pending 消息回收失败: stream={}, err={}", stream.streamKey(), e.toString());
            }
        }
    }

    private record RecoveryBatch(int recovered, List<TerminalTask> terminals) {
    }

    private record TerminalTask(KnowsTask task, TaskStream stream, String traceId,
                                int attemptNo, String error, TaskContext context) {
    }
}
