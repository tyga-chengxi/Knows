package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.queue.TaskBackoffPolicy;
import com.ruoyi.knows.queue.TaskOutboxRelay;
import com.ruoyi.knows.queue.TaskStatus;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.queue.TaskView;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * L2 隔离库测试：任务与 Outbox 同事务提交/回滚、uk_task_key 幂等、Relay XADD 发布与故障退避恢复。
 */
class TaskOutboxRelayIT extends AbstractM1QueueIT {

    @Test
    void submitWritesTaskAndOutboxAtomicallyAndRollsBackTogether() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String rollbackKey = "it-outbox-rollback-1";
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            taskQueue.submit(TaskSubmitRequest.builder()
                    .taskKey(rollbackKey)
                    .taskType(TaskTypes.RESUME_ANALYSIS)
                    .stream(TaskStream.RESUME)
                    .payload("{\"analysisId\":1}")
                    .build());
            throw new IllegalStateException("simulated business rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(taskQueue.find(rollbackKey)).isEmpty();
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_task_outbox WHERE task_key = ?", Long.class, rollbackKey))
                .isZero();
    }

    @Test
    void duplicateTaskKeyIsIdempotentAndRelayPublishesOnce() {
        TaskSubmitRequest request = TaskSubmitRequest.builder()
                .taskKey("it-outbox-idemp-1")
                .taskType(TaskTypes.RESUME_ANALYSIS)
                .stream(TaskStream.RESUME)
                .bizType("resume_analysis")
                .bizId("1001")
                .userId(101L)
                .payload("{\"analysisId\":1001}")
                .traceId("trace-it-outbox-1")
                .build();

        TaskView first = taskQueue.submit(request);
        TaskView second = taskQueue.submit(request);

        assertThat(first.status()).isEqualTo(TaskStatus.QUEUED);
        assertThat(second.taskId()).isEqualTo(first.taskId());
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_task WHERE task_key = ?", Long.class, request.taskKey()))
                .isEqualTo(1L);
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_task_outbox WHERE task_key = ?", Long.class, request.taskKey()))
                .isEqualTo(1L);

        int published = outboxRelay.relayOnce();
        assertThat(published).isEqualTo(1);
        assertThat(streamLength(TaskStream.RESUME.streamKey())).isEqualTo(1L);

        String outboxStatus = jdbc().queryForObject(
                "SELECT status FROM knows_task_outbox WHERE task_id = ?", String.class, first.taskId());
        assertThat(outboxStatus).isEqualTo("PUBLISHED");

        assertThat(outboxRelay.relayOnce()).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void relayFailureBacksOffAndCatchesUpAfterRedisRecovers() {
        TaskView submitted = taskQueue.submit(TaskSubmitRequest.builder()
                .taskKey("it-outbox-fail-recover-1")
                .taskType(TaskTypes.WEEKLY_REPORT)
                .stream(TaskStream.WEEKLY)
                .payload("{\"userId\":1,\"weekKey\":\"2026-W52\"}")
                .build());

        StringRedisTemplate brokenTemplate = Mockito.mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> brokenOps = Mockito.mock(StreamOperations.class);
        when(brokenTemplate.opsForStream()).thenReturn(brokenOps);
        when(brokenOps.add(anyString(), anyMap()))
                .thenThrow(new RedisConnectionFailureException("simulated redis down"));

        TaskOutboxRelay failingRelay = new TaskOutboxRelay(
                outboxMapper, brokenTemplate, envelopeCodec, queueConfig,
                new TaskBackoffPolicy(), transactionManager);

        assertThat(failingRelay.relayOnce()).isZero();

        Map<String, Object> row = jdbc().queryForMap(
                "SELECT outbox_id, status, retry_count, available_at, last_error FROM knows_task_outbox WHERE task_id = ?",
                submitted.taskId());
        assertThat(row.get("status")).isEqualTo("NEW");
        assertThat(((Number) row.get("retry_count")).intValue()).isEqualTo(1);
        assertThat(String.valueOf(row.get("last_error"))).contains("RedisConnectionFailureException");

        // 模拟退避到期且 Redis 恢复后追平
        jdbc().update("UPDATE knows_task_outbox SET available_at = ? WHERE task_id = ?",
                new Date(System.currentTimeMillis() - 1000L), submitted.taskId());
        List<KnowsTaskOutbox> pending = outboxMapper.selectPendingForUpdate(10, new Date());
        assertThat(pending).hasSize(1);

        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        assertThat(streamLength(TaskStream.WEEKLY.streamKey())).isEqualTo(1L);
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_task_outbox WHERE task_id = ?", String.class, submitted.taskId()))
                .isEqualTo("PUBLISHED");
    }
}
