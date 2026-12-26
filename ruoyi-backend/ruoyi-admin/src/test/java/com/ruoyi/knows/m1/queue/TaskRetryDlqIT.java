package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.domain.KnowsTaskAttempt;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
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
 * L2 隔离库测试：可重试异常退避重投、尝试耗尽进 DLQ + 终态回调、永久异常立即 DLQ 与 RETRY_WAIT 取消。
 */
class TaskRetryDlqIT extends AbstractM1QueueIT {

    @Test
    void retryableFailureBacksOffRequeuesAndMovesToDlqAfterMaxAttempts() {
        String taskType = "IT_RETRY_" + UUID.randomUUID().toString().substring(0, 8);
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger terminalCallbacks = new AtomicInteger();
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return taskType;
            }

            @Override
            public void handle(TaskContext ctx) {
                attempts.incrementAndGet();
                throw new TaskRetryableException("upstream 503");
            }

            @Override
            public void onTerminalFailure(TaskContext ctx, Throwable error) {
                terminalCallbacks.incrementAndGet();
            }
        });

        TaskView task = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-retry-" + taskType)
                .taskType(taskType)
                .stream(TaskStream.RESUME)
                .maxAttempts(2)
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);

        // 第 1 次尝试失败 -> RETRY_WAIT（未到期不被恢复）
        drainStreamOnce(TaskStream.RESUME);
        KnowsTask afterFirst = taskMapper.selectById(task.taskId());
        assertThat(afterFirst.getStatus()).isEqualTo(TaskStatus.RETRY_WAIT.name());
        assertThat(afterFirst.getAttemptCount()).isEqualTo(1);
        assertThat(afterFirst.getNextVisibleAt()).isAfter(new Date());
        assertThat(taskRecovery.recoverOnce()).isZero();
        assertThat(terminalCallbacks.get()).isZero();

        // 模拟退避到期 -> 恢复重投 -> 第 2 次尝试耗尽 -> FAILED + DLQ + 终态回调一次
        jdbc().update("UPDATE knows_task SET next_visible_at = ? WHERE task_id = ?",
                new Date(System.currentTimeMillis() - 1000L), task.taskId());
        assertThat(taskRecovery.recoverOnce()).isEqualTo(1);
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        drainStreamOnce(TaskStream.RESUME);

        KnowsTask failed = taskMapper.selectById(task.taskId());
        assertThat(failed.getStatus()).isEqualTo(TaskStatus.FAILED.name());
        assertThat(failed.getAttemptCount()).isEqualTo(2);
        assertThat(failed.getDlqAt()).isNotNull();
        assertThat(failed.getLastError()).contains("upstream 503");
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(terminalCallbacks.get()).isEqualTo(1);
        assertThat(streamLength(TaskStream.RESUME.dlqStreamKey())).isEqualTo(1L);

        List<KnowsTaskAttempt> audit = attemptMapper.selectByTaskId(task.taskId());
        assertThat(audit).hasSize(2);
        assertThat(audit).allMatch(a -> "FAILED".equals(a.getStatus()));
    }

    @Test
    void permanentExceptionImmediatelyMovesToDlqAndRetryWaitCanBeCancelled() {
        String permType = "IT_PERM_" + UUID.randomUUID().toString().substring(0, 8);
        AtomicInteger permCallbacks = new AtomicInteger();
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return permType;
            }

            @Override
            public void handle(TaskContext ctx) {
                throw new TaskPermanentException("invalid business payload");
            }

            @Override
            public void onTerminalFailure(TaskContext ctx, Throwable error) {
                permCallbacks.incrementAndGet();
            }
        });

        TaskView permTask = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-perm-" + permType)
                .taskType(permType)
                .stream(TaskStream.WEEKLY)
                .maxAttempts(3)
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        drainStreamOnce(TaskStream.WEEKLY);

        KnowsTask permSaved = taskMapper.selectById(permTask.taskId());
        assertThat(permSaved.getStatus()).isEqualTo(TaskStatus.FAILED.name());
        assertThat(permSaved.getAttemptCount()).isEqualTo(1);
        assertThat(permSaved.getDlqAt()).isNotNull();
        assertThat(permCallbacks.get()).isEqualTo(1);
        assertThat(streamLength(TaskStream.WEEKLY.dlqStreamKey())).isEqualTo(1L);

        // RETRY_WAIT 状态下取消后不再被恢复重投
        String cancelRetryType = "IT_CR_" + UUID.randomUUID().toString().substring(0, 8);
        taskHandlerRegistry.register(new TaskHandler() {
            @Override
            public String taskType() {
                return cancelRetryType;
            }

            @Override
            public void handle(TaskContext ctx) {
                throw new TaskRetryableException("temp err");
            }
        });
        TaskView waitTask = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-cr-" + cancelRetryType)
                .taskType(cancelRetryType)
                .stream(TaskStream.WEEKLY)
                .maxAttempts(3)
                .build());
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        drainStreamOnce(TaskStream.WEEKLY);
        assertThat(taskMapper.selectById(waitTask.taskId()).getStatus()).isEqualTo(TaskStatus.RETRY_WAIT.name());

        assertThat(taskQueue.cancel(waitTask.taskKey())).isTrue();
        jdbc().update("UPDATE knows_task SET next_visible_at = ? WHERE task_id = ?",
                new Date(System.currentTimeMillis() - 1000L), waitTask.taskId());
        assertThat(taskRecovery.recoverOnce()).isZero();
        assertThat(taskMapper.selectById(waitTask.taskId()).getStatus()).isEqualTo(TaskStatus.CANCELLED.name());
    }
}
