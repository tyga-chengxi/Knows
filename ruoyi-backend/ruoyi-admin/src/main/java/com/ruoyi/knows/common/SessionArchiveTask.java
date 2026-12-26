package com.ruoyi.knows.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.mapper.KnowsChatRecordMapper;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import com.ruoyi.system.service.ISysConfigService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 会话闲置自动归档任务
 *
 * 规则（架构定稿三.4）：每天扫描「进行中」会话，闲置时长超过后台可配置天数
 * （sys_config 键 knows.session.archiveDays，默认7天）自动置为已归档。
 * 闲置时间 = max(最后一条聊天时间, 会话开始时间)（无聊天记录时以开始时间为准）。
 * 归档后会话只读（validateActive 已拦截非进行中），复盘/Word导出正常可用。
 *
 * @author ruoyi
 */
@Component
@ConditionalOnProperty(prefix = "knows.worker", name = "scheduled-enabled",
        havingValue = "true", matchIfMissing = true)
public class SessionArchiveTask {

    private static final Logger log = LoggerFactory.getLogger(SessionArchiveTask.class);

    /** 后台可配置：会话归档时长（sys_config 键，默认7天） */
    private static final String CONFIG_ARCHIVE_DAYS = "knows.session.archiveDays";
    /** 配置缺省/非法时回退默认值 */
    private static final int DEFAULT_ARCHIVE_DAYS = 7;
    /** 每批扫描行数（防全表压力） */
    private static final int BATCH_SIZE = 200;
    /** 单次执行最大批次数（封顶防长跑） */
    private static final int MAX_BATCHES = 10;

    private final KnowsInterviewSessionMapper sessionMapper;
    private final KnowsChatRecordMapper chatMapper;
    private final ISysConfigService sysConfigService;

    public SessionArchiveTask(KnowsInterviewSessionMapper sessionMapper,
                              KnowsChatRecordMapper chatMapper,
                              ISysConfigService sysConfigService) {
        this.sessionMapper = sessionMapper;
        this.chatMapper = chatMapper;
        this.sysConfigService = sysConfigService;
    }

    /** 每日凌晨3点执行（避开业务高峰） */
    @Scheduled(cron = "0 0 3 * * ?")
    @SchedulerLock(name = KnowsLockNames.SESSION_ARCHIVE, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void archiveIdleSessions() {
        int archiveDays = resolveArchiveDays();
        Date cutoffDate = new Date(System.currentTimeMillis() - archiveDays * 24L * 60 * 60 * 1000);
        int totalArchived = 0;

        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            // 候选粗筛：进行中 + 开始时间早于截止（按开始时间升序，保证优先处理最老会话）
            List<KnowsInterviewSession> candidates = sessionMapper.selectList(
                    new LambdaQueryWrapper<KnowsInterviewSession>()
                            .eq(KnowsInterviewSession::getStatus, "0")
                            .lt(KnowsInterviewSession::getStartedAt, cutoffDate)
                            .orderByAsc(KnowsInterviewSession::getStartedAt)
                            .last("limit " + BATCH_SIZE));
            if (candidates.isEmpty()) {
                break;
            }

            // 一次分组查询取出各会话最后一条聊天时间
            List<String> ids = candidates.stream()
                    .map(KnowsInterviewSession::getSessionId)
                    .collect(Collectors.toList());
            Map<String, Date> lastTimeMap = chatMapper.selectMaps(
                            new QueryWrapper<KnowsChatRecord>()
                                    .select("session_id, max(created_at) as lastTime")
                                    .in("session_id", ids)
                                    .groupBy("session_id"))
                    .stream()
                    .collect(Collectors.toMap(
                            m -> String.valueOf(m.get("session_id")),
                            m -> (Date) m.get("lastTime")));

            int archivedInBatch = 0;
            for (KnowsInterviewSession s : candidates) {
                // 闲置时间 = max(最后聊天时间, 开始时间)；无聊天记录时以开始时间为准
                Date lastActivity = lastTimeMap.getOrDefault(s.getSessionId(), s.getStartedAt());
                if (lastActivity != null && lastActivity.getTime() < cutoffDate.getTime()) {
                    KnowsInterviewSession upd = new KnowsInterviewSession();
                    upd.setSessionId(s.getSessionId());
                    upd.setStatus("2");
                    upd.setArchivedAt(new Date());
                    upd.setUpdateTime(new Date());
                    upd.setUpdateBy("system");
                    sessionMapper.updateById(upd);
                    archivedInBatch++;
                }
            }
            totalArchived += archivedInBatch;
            // 本批未满额归档说明后页多为活跃会话，提前结束避免空扫描
            if (archivedInBatch < BATCH_SIZE) {
                break;
            }
        }
        if (totalArchived > 0) {
            log.info("会话归档任务：本次归档 {} 个闲置会话（{} 天无活动）", totalArchived, archiveDays);
        }
    }

    /** 从 sys_config 读取归档天数；未配置或非法回退默认7 */
    private int resolveArchiveDays() {
        String val = sysConfigService.selectConfigByKey(CONFIG_ARCHIVE_DAYS);
        if (StringUtils.isNotBlank(val)) {
            try {
                int n = Integer.parseInt(val.trim());
                if (n > 0) {
                    return n;
                }
            } catch (NumberFormatException ignored) {
                // 非法配置值 → 回退默认
            }
        }
        return DEFAULT_ARCHIVE_DAYS;
    }
}
