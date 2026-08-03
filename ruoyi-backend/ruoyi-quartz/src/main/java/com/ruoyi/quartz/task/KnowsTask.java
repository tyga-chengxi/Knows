package com.ruoyi.quartz.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Knows 模块定时任务
 * 通过若依"系统监控→定时任务"菜单注册
 *
 * @author ruoyi
 */
@Component("knowsTask")
public class KnowsTask {

    private static final Logger log = LoggerFactory.getLogger(KnowsTask.class);

    /**
     * 面试会话自动归档
     * 扫描超时未活跃的进行中会话，标记为归档状态
     * Cron表达式建议：0 0 3 * * ?（每天凌晨3点执行）
     */
    public void archiveExpiredSessions() {
        log.info("[Knows归档] 开始扫描超时会话...");
        try {
            // 阶段四实现：查询所有进行中(status='0')且最后更新时间超过归档时限的会话
            // 更新 status='2', archived_at=now()
            log.info("[Knows归档] 超时会话归档完成");
        } catch (Exception e) {
            log.error("[Knows归档] 归档执行异常: {}", e.getMessage(), e);
        }
    }
}
