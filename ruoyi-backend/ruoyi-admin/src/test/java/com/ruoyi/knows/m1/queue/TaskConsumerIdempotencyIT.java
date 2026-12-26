package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.domain.KnowsTaskAttempt;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskEnvelope;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskStatus;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskView;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L2 隔离库测试：消费幂等（重复投递单执行）、崩溃租约过期恢复、活跃租约保护与取消任务跳过。
 */
class TaskConsumerIdempotencyIT extends AbstractM1QueueIT {

    @Test
    void duplicateDeliveryExecutesHandlerExactlyOnce() {
        String taskType = "IT_IDEMP_" + UUID.randomUUID().toString().substring(0, 8);
        AtomicInteger runs = new AtomicInteger();
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return taskType;
            }

            @Override
            public void handle(TaskContext ctx) {
                runs.incrementAndGet();
            }
        });

        TaskView task = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-dup-" + taskType)
                .taskType(taskType)
                .stream(TaskStream.RESUME)
                .payload("{\"id\":1}")
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);

        // 人为再向 Stream 投递一条相同信封模拟重复投递
        TaskEnvelope duplicate = new TaskEnvelope(task.taskId(), task.taskKey(), taskType, task.traceId(), 0);
        coreRedisTemplate.opsForStream().add(TaskStream.RESUME.streamKey(), envelopeCodec.toStreamFields(duplicate));

        int handled = drainStreamOnce(TaskStream.RESUME);
        assertThat(handled).isEqualTo(2);
        assertThat(runs.get()).isEqualTo(1);

        KnowsTask saved = taskMapper.selectById(task.taskId());
        assertThat(saved.getStatus()).isEqualTo(TaskStatus.SUCCEEDED.name());
        assertThat(saved.getAttemptCount()).isEqualTo(1);

        List<KnowsTaskAttempt> attempts = attemptMapper.selectByTaskId(task.taskId());
        assertThat(attempts).hasSize(1);
        assertThat(attempts.get(0).getStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void expiredLeaseRecoveredAndCompletedWhileActiveLeaseProtected() {
        String taskType = "IT_LEASE_" + UUID.randomUUID().toString().substring(0, 8);
        AtomicInteger runs = new AtomicInteger();
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return taskType;
            }

            @Override
            public void handle(TaskContext ctx) {
                runs.incrementAndGet();
            }
        });

        TaskView task = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-lease-" + taskType)
                .taskType(taskType)
                .stream(TaskStream.RESUME)
                .maxAttempts(3)
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);

        // 模拟另一 worker 持有有效租约（未来 2 分钟过期），此时恢复与重复消费均不可抢占
        Date futureLease = new Date(System.currentTimeMillis() + 120_000L);
        jdbc().update("UPDATE knows_task SET status='RUNNING', lease_owner='alive-worker', "
                + "lease_expires_at=?, attempt_count=1 WHERE task_id=?", futureLease, task.taskId());
        attemptMapper.insertStart(task.taskId(), 1, "alive-worker", new Date(), task.traceId());

        assertThat(taskRecovery.recoverOnce()).isZero();
        drainStreamOnce(TaskStream.RESUME);
        assertThat(runs.get()).isZero();

        // 模拟 alive-worker 崩溃导致租约过期
        Date pastLease = new Date(System.currentTimeMillis() - 5_000L);
        jdbc().update("UPDATE knows_task SET lease_expires_at=? WHERE task_id=?", pastLease, task.taskId());

        assertThat(taskRecovery.recoverOnce()).isEqualTo(1);
        assertThat(taskMapper.selectById(task.taskId()).getStatus()).isEqualTo(TaskStatus.QUEUED.name());

        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        drainStreamOnce(TaskStream.RESUME);

        assertThat(runs.get()).isEqualTo(1);
        KnowsTask completed = taskMapper.selectById(task.taskId());
        assertThat(completed.getStatus()).isEqualTo(TaskStatus.SUCCEEDED.name());
        assertThat(completed.getAttemptCount()).isEqualTo(2);
    }

    @Test
    void cancelledQueuedTaskIsSkippedWithoutExecutingHandler() {
        String taskType = "IT_CANCEL_" + UUID.randomUUID().toString().substring(0, 8);
        AtomicInteger runs = new AtomicInteger();
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return taskType;
            }

            @Override
            public void handle(TaskContext ctx) {
                runs.incrementAndGet();
            }
        });

        TaskView task = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-cancel-" + taskType)
                .taskType(taskType)
                .stream(TaskStream.RESUME)
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        assertThat(taskQueue.cancel(task.taskKey())).isTrue();
        assertThat(taskQueue.cancel(task.taskKey())).isFalse();

        drainStreamOnce(TaskStream.RESUME);
        assertThat(runs.get()).isZero();
        assertThat(taskMapper.selectById(task.taskId()).getStatus()).isEqualTo(TaskStatus.CANCELLED.name());
    }
}
