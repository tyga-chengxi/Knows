package com.ruoyi.knows.common;

import com.ruoyi.knows.config.KnowsLockNames;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.Date;

/**
 * 临时音频文件清理任务（兜底）
 *
 * 规则（架构定稿）：每天定时扫系统临时目录下 knows-asr/，
 * 删除创建时间超过 1 小时的文件（防止进程崩溃残留音频）。
 * 正常流程中临时文件已由 Controller finally 删除，本任务仅为兜底。
 *
 * @author ruoyi
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class AsrTempFileCleanTask {

    private static final Logger log = LoggerFactory.getLogger(AsrTempFileCleanTask.class);

    /** 临时音频目录名 */
    private static final String ASR_TMP_DIR = "knows-asr";
    /** 文件保留时长：超过 1 小时删除 */
    private static final long KEEP_MILLIS = 60L * 60 * 1000;

    /** 每天凌晨 2 点执行（避开业务高峰） */
    @Scheduled(cron = "0 0 2 * * ?")
    @SchedulerLock(name = KnowsLockNames.ASR_TEMP_CLEAN, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void cleanExpiredFiles() {
        File dir = new File(System.getProperty("java.io.tmpdir"), ASR_TMP_DIR);
        if (!dir.exists() || !dir.isDirectory()) {
            return;
        }
        Date now = new Date();
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        int deleted = 0;
        for (File f : files) {
            if (f.isFile() && f.lastModified() < now.getTime() - KEEP_MILLIS) {
                if (f.delete()) {
                    deleted++;
                } else {
                    log.warn("临时音频文件删除失败: {}", f.getAbsolutePath());
                }
            }
        }
        if (deleted > 0) {
            log.info("临时音频清理任务：删除 {} 个过期文件", deleted);
        }
    }
}
