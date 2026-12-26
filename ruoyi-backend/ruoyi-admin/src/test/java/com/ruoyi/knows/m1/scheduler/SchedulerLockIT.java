package com.ruoyi.knows.m1.scheduler;

import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L2 隔离库测试：ShedLock JDBC 多实例互斥、锁过期后接管与 sys_job 清理规则验证。
 */
class SchedulerLockIT extends AbstractIsolatedDbIT {

    @Test
    void twoInstancesContendingSameLockExecuteOnlyOnceAndTakeOverAfterExpiry() throws Exception {
        JdbcTemplate jdbc = jdbc();
        LockProvider providerA = newLockProvider(jdbc, "worker-a");
        LockProvider providerB = newLockProvider(jdbc, "worker-b");
        LockingTaskExecutor execA = new DefaultLockingTaskExecutor(providerA);
        LockingTaskExecutor execB = new DefaultLockingTaskExecutor(providerB);

        AtomicInteger executed = new AtomicInteger();
        CountDownLatch insideLock = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> execA.executeWithLock((Runnable) () -> {
                executed.incrementAndGet();
                insideLock.countDown();
                try {
                    releaseLock.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, new LockConfiguration(Instant.now(), KnowsLockNames.QUEUE_OUTBOX_RELAY,
                    Duration.ofSeconds(10), Duration.ofSeconds(5))));

            assertThat(insideLock.await(5, TimeUnit.SECONDS)).isTrue();

            // 另一实例在锁有效期内尝试获取同一锁名 -> 必须跳过
            execB.executeWithLock((Runnable) executed::incrementAndGet,
                    new LockConfiguration(Instant.now(), KnowsLockNames.QUEUE_OUTBOX_RELAY,
                            Duration.ofSeconds(10), Duration.ofSeconds(5)));
            releaseLock.countDown();
            f1.get(5, TimeUnit.SECONDS);

            assertThat(executed.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM shedlock WHERE name = ?", Long.class, KnowsLockNames.QUEUE_OUTBOX_RELAY))
                    .isEqualTo(1L);

            // 模拟锁已过期（lock_until 置为过去），另一实例可接管执行
            jdbc.update("UPDATE shedlock SET lock_until = DATE_SUB(NOW(3), INTERVAL 1 SECOND) WHERE name = ?",
                    KnowsLockNames.QUEUE_OUTBOX_RELAY);
            execB.executeWithLock((Runnable) executed::incrementAndGet,
                    new LockConfiguration(Instant.now(), KnowsLockNames.QUEUE_OUTBOX_RELAY,
                            Duration.ofSeconds(5), Duration.ZERO));
            assertThat(executed.get()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sysJobCleanupSqlPausesKnowsDuplicateJobsWhilePreservingSystemDefaults() {
        JdbcTemplate jdbc = jdbc();
        jdbc.update("DELETE FROM sys_job WHERE job_id = 9901");
        try {
            jdbc.update("INSERT INTO sys_job (job_id, job_name, job_group, invoke_target, cron_expression, "
                    + "misfire_policy, concurrent, status, create_by, create_time, remark) "
                    + "VALUES (9901, 'IT周报重复任务', 'DEFAULT', 'knowsNotifyTask.sendWeeklyReports', "
                    + "'0 0 20 ? * SUN', '3', '1', '0', 'it', NOW(), 'it')");

            int affected = jdbc.update(
                    "UPDATE sys_job SET status = '1', "
                            + "remark = CONCAT(IFNULL(remark, ''), ' [M1 暂停: Knows 调度已由 @Scheduled+ShedLock 独占]') "
                            + "WHERE job_id NOT IN (1, 2, 3) "
                            + "AND (invoke_target LIKE 'knowsNotifyTask.%' OR invoke_target LIKE 'knows%Task.%' "
                            + "OR invoke_target IN ('asrTempFileCleanTask.cleanExpiredFiles', 'sessionArchiveTask.archiveIdleSessions')) "
                            + "AND status <> '1'");
            assertThat(affected).isGreaterThanOrEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT status FROM sys_job WHERE job_id = 9901", String.class))
                    .isEqualTo("1");
            // 系统默认任务（job_id 1/2/3）保持未被追加 M1 暂停标记
            Long touchedDefaults = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sys_job WHERE job_id IN (1, 2, 3) AND remark LIKE '%M1 暂停%'", Long.class);
            assertThat(touchedDefaults).isZero();
        } finally {
            jdbc.update("DELETE FROM sys_job WHERE job_id = 9901");
        }
    }

    private static LockProvider newLockProvider(JdbcTemplate jdbc, String lockedBy) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc)
                .withTableName("shedlock")
                .withLockedByValue(lockedBy)
                .usingDbTime()
                .build());
    }
}
