package com.ruoyi.knows.turn;

import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.config.KnowsTurnConfig;
import com.ruoyi.knows.mapper.KnowsTurnEventMapper;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * M2 回合历史事件清理定时任务（默认保留 7 天，ShedLock 多实例互斥）。
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class TurnEventCleanTask {

    private static final Logger log = LoggerFactory.getLogger(TurnEventCleanTask.class);
    private static final int BATCH_SIZE = 1000;
    private static final int MAX_BATCHES = 20;

    private final KnowsTurnEventMapper eventMapper;
    private final KnowsTurnConfig config;

    public TurnEventCleanTask(KnowsTurnEventMapper eventMapper, KnowsTurnConfig config) {
        this.eventMapper = eventMapper;
        this.config = config;
    }

    @Scheduled(cron = "0 30 4 * * ?")
    @SchedulerLock(name = KnowsLockNames.TURN_EVENT_CLEAN, lockAtMostFor = "PT20M", lockAtLeastFor = "PT1M")
    public void cleanExpiredEvents() {
        int days = config == null ? 7 : Math.max(1, config.getEventRetentionDays());
        Date cutoff = new Date(System.currentTimeMillis() - days * 24L * 60 * 60 * 1000L);
        int totalDeleted = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int deleted = eventMapper.deleteOlderThan(cutoff, BATCH_SIZE);
            totalDeleted += deleted;
            if (deleted < BATCH_SIZE) {
                break;
            }
        }
        if (totalDeleted > 0) {
            log.info("回合事件清理完成: deleted={}, retentionDays={}", totalDeleted, days);
        }
    }
}
