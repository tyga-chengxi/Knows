package com.ruoyi.knows.queue;

import com.ruoyi.knows.config.KnowsLockNames;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * M1 任务恢复调度壳：仅负责固定延迟触发与 ShedLock 多实例互斥，
 * 异常捕获记日志不中断后续调度；恢复正确性依赖任务表 CAS 与 Outbox。
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class TaskRecoveryTask {

    private static final Logger log = LoggerFactory.getLogger(TaskRecoveryTask.class);

    private final TaskRecovery taskRecovery;

    public TaskRecoveryTask(TaskRecovery taskRecovery) {
        this.taskRecovery = taskRecovery;
    }

    @Scheduled(fixedDelayString = "${knows.queue.recovery.interval-ms:10000}")
    @SchedulerLock(name = KnowsLockNames.QUEUE_RECOVERY, lockAtMostFor = "PT30S", lockAtLeastFor = "PT1S")
    public void recover() {
        try {
            taskRecovery.recoverOnce();
        } catch (Exception e) {
            log.error("任务恢复调度执行失败: {}", e.toString());
        }
    }
}
