package com.ruoyi.knows.common;

import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.storage.AsrTempObjectService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 临时音频文件清理任务（兜底）
 *
 * 规则（架构定稿）：每天定时清理系统临时目录 knows-asr/ 及 local 对象存储模式下
 * knows-asr-temp/ 中超过 1 小时的残留文件（MinIO 模式由桶 1 天生命周期兜底）。
 * 正常流程中临时对象与本地临时文件已由 Controller finally 双清理，本任务仅为兜底。
 *
 * @author ruoyi
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class AsrTempFileCleanTask {

    private static final Logger log = LoggerFactory.getLogger(AsrTempFileCleanTask.class);

    private final AsrTempObjectService asrTempObjectService;

    public AsrTempFileCleanTask(AsrTempObjectService asrTempObjectService) {
        this.asrTempObjectService = asrTempObjectService;
    }

    /** 每天凌晨 2 点执行（避开业务高峰） */
    @Scheduled(cron = "0 0 2 * * ?")
    @SchedulerLock(name = KnowsLockNames.ASR_TEMP_CLEAN, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void cleanExpiredFiles() {
        int deleted = asrTempObjectService.cleanExpiredLocalLegacy();
        if (deleted > 0) {
            log.info("临时音频清理任务：删除 {} 个过期文件", deleted);
        }
    }
}
