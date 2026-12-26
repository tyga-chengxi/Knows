package com.ruoyi.knows.queue;

import com.ruoyi.knows.config.KnowsLockNames;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * M1 Outbox Relay 调度壳：仅负责固定延迟触发与 ShedLock 多实例互斥，
 * 异常捕获记日志不中断后续调度；继承幂等由 Outbox 行锁与消费端 CAS 保证。
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class TaskOutboxRelayTask {

    private static final Logger log = LoggerFactory.getLogger(TaskOutboxRelayTask.class);

    private final TaskOutboxRelay outboxRelay;

    public TaskOutboxRelayTask(TaskOutboxRelay outboxRelay) {
        this.outboxRelay = outboxRelay;
    }

    @Scheduled(fixedDelayString = "${knows.queue.relay.interval-ms:2000}")
    @SchedulerLock(name = KnowsLockNames.QUEUE_OUTBOX_RELAY, lockAtMostFor = "PT15S", lockAtLeastFor = "PT1S")
    public void relay() {
        try {
            outboxRelay.relayOnce();
        } catch (Exception e) {
            log.error("Outbox Relay 调度执行失败: {}", e.toString());
        }
    }
}
