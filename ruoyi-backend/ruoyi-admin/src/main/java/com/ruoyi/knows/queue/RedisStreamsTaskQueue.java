package com.ruoyi.knows.queue;

import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.mapper.KnowsTaskMapper;
import com.ruoyi.knows.mapper.KnowsTaskOutboxMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Date;
import java.util.Optional;

/**
 * M1 任务队列 MySQL 实现：提交时在事务内写 knows_task + knows_task_outbox，
 * 依赖 uk_task_key 与 INSERT IGNORE 保证幂等，Redis 消息由 Outbox Relay 异步发布。
 */
@Component
public class RedisStreamsTaskQueue implements TaskQueue {

    private final KnowsTaskMapper taskMapper;
    private final KnowsTaskOutboxMapper outboxMapper;
    private final TaskEnvelopeCodec codec;
    private final TransactionTemplate transactionTemplate;

    public RedisStreamsTaskQueue(KnowsTaskMapper taskMapper,
                                 KnowsTaskOutboxMapper outboxMapper,
                                 TaskEnvelopeCodec codec,
                                 PlatformTransactionManager transactionManager) {
        this.taskMapper = taskMapper;
        this.outboxMapper = outboxMapper;
        this.codec = codec;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public TaskView submit(TaskSubmitRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("任务提交请求不能为空");
        }
        TaskView view = transactionTemplate.execute(status -> submitInTransaction(request));
        if (view == null) {
            throw new IllegalStateException("任务提交事务未返回结果: " + request.taskKey());
        }
        return view;
    }

    private TaskView submitInTransaction(TaskSubmitRequest request) {
        Date now = new Date();
        KnowsTask task = new KnowsTask();
        task.setTaskKey(request.taskKey());
        task.setTaskType(request.taskType());
        task.setStreamKey(request.stream().streamKey());
        task.setBizType(request.bizType());
        task.setBizId(request.bizId());
        task.setUserId(request.userId());
        task.setPayload(request.payload());
        task.setTraceId(request.traceId());
        task.setStatus(TaskStatus.QUEUED.name());
        task.setAttemptCount(0);
        task.setMaxAttempts(request.maxAttempts());
        task.setCreateTime(now);
        task.setUpdateTime(now);

        int inserted = taskMapper.insertIgnore(task);
        if (inserted != 1 || task.getTaskId() == null) {
            KnowsTask existing = taskMapper.selectByKey(request.taskKey());
            if (existing == null) {
                throw new IllegalStateException("任务幂等插入失败: " + request.taskKey());
            }
            return toView(existing);
        }

        TaskEnvelope envelope = new TaskEnvelope(task.getTaskId(), task.getTaskKey(),
                task.getTaskType(), task.getTraceId(), 0);
        KnowsTaskOutbox outbox = new KnowsTaskOutbox();
        outbox.setTaskId(task.getTaskId());
        outbox.setTaskKey(task.getTaskKey());
        outbox.setStreamKey(task.getStreamKey());
        outbox.setEventType("ENQUEUE");
        outbox.setPayload(codec.encode(envelope));
        outbox.setStatus("NEW");
        outbox.setRetryCount(0);
        outbox.setAvailableAt(now);
        outboxMapper.insert(outbox);

        KnowsTask saved = taskMapper.selectById(task.getTaskId());
        return toView(saved != null ? saved : task);
    }

    @Override
    public Optional<TaskView> find(String taskKey) {
        if (taskKey == null || taskKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(taskMapper.selectByKey(taskKey.trim())).map(RedisStreamsTaskQueue::toView);
    }

    @Override
    public Optional<TaskView> findById(Long taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(taskMapper.selectById(taskId)).map(RedisStreamsTaskQueue::toView);
    }

    @Override
    public boolean cancel(String taskKey) {
        if (taskKey == null || taskKey.isBlank()) {
            return false;
        }
        return taskMapper.cancelByKey(taskKey.trim()) > 0;
    }

    private static TaskView toView(KnowsTask task) {
        if (task == null) {
            return null;
        }
        TaskStatus status = TaskStatus.parse(task.getStatus());
        TaskStream stream = TaskStream.fromStreamKey(task.getStreamKey());
        return new TaskView(
                task.getTaskId(),
                task.getTaskKey(),
                task.getTaskType(),
                stream,
                task.getBizType(),
                task.getBizId(),
                task.getUserId(),
                task.getPayload(),
                task.getTraceId(),
                status,
                task.getAttemptCount() == null ? 0 : task.getAttemptCount(),
                task.getMaxAttempts() == null ? TaskTypes.DEFAULT_MAX_ATTEMPTS : task.getMaxAttempts(),
                task.getNextVisibleAt(),
                task.getLeaseOwner(),
                task.getLeaseExpiresAt(),
                task.getLastError(),
                task.getDlqAt(),
                task.getCreateTime(),
                task.getUpdateTime()
        );
    }
}
