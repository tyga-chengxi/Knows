package com.ruoyi.knows.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.knows.common.logging.LogMasker;
import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.domain.KnowsNotifySetting;
import com.ruoyi.knows.mapper.KnowsJobApplicationMapper;
import com.ruoyi.knows.service.IKnowsNotifyService;
import com.ruoyi.knows.service.IKnowsWeeklyReportService;
import com.ruoyi.common.core.domain.entity.SysDictData;
import com.ruoyi.system.mapper.SysDictDataMapper;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息通知定时任务（投递跟进提醒 + 周报复盘）
 *
 * 与 soul_chat 的 SoulTodoRemindTask 的差异（刻意的三处改进）：
 *   ① 一用户一封汇总：那边一条待办发一封，用户有 5 条待办就收 5 封信；这里按用户聚合；
 *   ② 先占位后发送：那边是"发送成功才写 reminded_at"，多实例下两个实例都会先发出去；
 *      这里先在 knows_notify_log 以唯一键 (user, type, biz_key) 抢占，抢占失败即跳过；
 *   ③ 有发送日志：那边只有 log.info，站内看不到发过什么，这里每次尝试都落一行可查记录。
 *
 * 调度线程：两个任务共用 Spring 默认调度线程，故 application.yml 里把
 * spring.task.scheduling.pool.size 调到 2 —— 否则周报生成（可能跑几分钟）会把每 60 秒的提醒扫描堵死。
 *
 * @author ruoyi
 */
@Slf4j
@Component
public class KnowsNotifyTask {

    /** 单轮扫描的用户数上限（防一次扫描把 SMTP 打爆） */
    private static final int BATCH_LIMIT = 100;

    /** 无跟进日期的投递，停滞多少天后才纳入提醒（默认值与设置表默认值一致） */
    private static final int DEFAULT_IDLE_DAYS = 4;
    /** 同一投递的提醒间隔（天） */
    private static final int DEFAULT_INTERVAL_DAYS = 2;

    /** 投递终态（Offer/已挂/已放弃）——终态不再打扰 */
    private static final Set<String> TERMINAL_STATUS = Set.of("6", "7", "8");

    private static final String DICT_APPLY_STATUS = "knows_apply_status";

    private final IKnowsNotifyService notifyService;
    private final IKnowsWeeklyReportService weeklyReportService;
    private final KnowsJobApplicationMapper applicationMapper;
    private final SysDictDataMapper dictDataMapper;
    private final KnowsMailSender mailSender;

    /** 周报 cron（默认周日 20:00；如需管理员在「系统监控→定时任务」改，可另注册 sys_job 调 sendWeeklyReports） */
    @Value("${knows.notify.weekly-cron:0 0 20 ? * SUN}")
    private String weeklyCron;

    public KnowsNotifyTask(IKnowsNotifyService notifyService,
                           IKnowsWeeklyReportService weeklyReportService,
                           KnowsJobApplicationMapper applicationMapper,
                           SysDictDataMapper dictDataMapper,
                           KnowsMailSender mailSender) {
        this.notifyService = notifyService;
        this.weeklyReportService = weeklyReportService;
        this.applicationMapper = applicationMapper;
        this.dictDataMapper = dictDataMapper;
        this.mailSender = mailSender;
    }

    /**
     * 投递跟进提醒（每分钟扫描一次）
     *
     * 触发条件（同时满足）：
     *   ① 用户已开启提醒；
     *   ② 投递未终结；
     *   ③ 「next_date 到期/逾期」或「超过停滞阈值没有更新」；
     *   ④ 该投递距上次提醒已超过 reminder_interval_days（默认 2 天）。
     *
     * 为什么用「每分钟扫 + 时间戳间隔判定」而不是 cron 的每 2 天：
     *   cron 按"月内日号步进 2"的写法在月初/月末会出现 1 天或 3 天的间隔，
     *   而"时间戳 + 间隔"是精确的 2 天，且与用户各自的上次提醒时间独立。
     */
    @Scheduled(fixedDelay = 60_000L)
    @SchedulerLock(name = KnowsLockNames.NOTIFY_FOLLOW_UP_REMINDERS,
            lockAtMostFor = "PT2M", lockAtLeastFor = "PT10S")
    public void sendFollowUpReminders() {
        try {
            List<KnowsNotifySetting> settings = notifyService.listEnabled(IKnowsNotifyService.TYPE_REMIND);
            if (settings.isEmpty()) {
                return;
            }
            LocalDate today = LocalDate.now();
            String bizKey = today.toString();
            int sent = 0;
            for (KnowsNotifySetting setting : settings) {
                try {
                    if (remindOne(setting, today, bizKey)) {
                        sent++;
                    }
                } catch (Exception e) {
                    // 单个用户失败不影响其他用户
                    log.warn("[投递提醒] 用户 {} 处理失败: {}", setting.getUserId(), e.getMessage());
                }
            }
            if (sent > 0) {
                log.info("[投递提醒] 本轮发送 {} 封（扫描用户 {}）", sent, settings.size());
            }
        } catch (Exception e) {
            log.error("[投递提醒] 扫描异常", e);
        }
    }

    /** 为单个用户处理提醒；返回是否发送成功 */
    private boolean remindOne(KnowsNotifySetting setting, LocalDate today, String bizKey) {
        Long userId = setting.getUserId();
        int intervalDays = safe(setting.getReminderIntervalDays(), DEFAULT_INTERVAL_DAYS);
        int idleDays = safe(setting.getIdleDaysThreshold(), DEFAULT_IDLE_DAYS);

        List<KnowsJobApplication> due = selectDue(userId, today, intervalDays, idleDays);
        if (due.isEmpty()) {
            return false;
        }

        // 先占位：同一用户同一天只允许一封信（重复扫描/多实例并发都只有一个能占位成功）
        Long logId = notifyService.claim(userId, IKnowsNotifyService.TYPE_REMIND, bizKey);
        if (logId == null) {
            return false;
        }

        String title = "【Knows 投递提醒】" + due.size() + " 条投递待跟进";
        String summary = summarize(due);
        String email = notifyService.resolveEmail(setting);
        if (!mailSender.isConfigured()) {
            notifyService.markResult(logId, IKnowsNotifyService.LOG_NO_CONFIG, email, title, summary,
                    due.size(), "邮件通道未配置（缺少 MAIL_USERNAME/MAIL_PASSWORD）");
            return false;
        }
        if (email.isBlank()) {
            notifyService.markResult(logId, IKnowsNotifyService.LOG_SKIPPED, "", title, summary, due.size(),
                    "未找到收件邮箱");
            return false;
        }

        try {
            String html = KnowsMailTemplate.reminderBody(
                    "你之前记录的投递有以下需要跟进：", buildItems(due, today),
                    "若已收到结果，请在「投递日志」更新状态；终态（Offer/已挂/已放弃）自动停止提醒。");
            mailSender.sendHtml(email, title, html);
            notifyService.markResult(logId, IKnowsNotifyService.LOG_SENT, email, title, summary, due.size(), null);
            markReminded(due);
            return true;
        } catch (Exception e) {
            log.warn("[投递提醒] 发送失败 userId={} to={} err={}", userId, LogMasker.maskEmail(email), e.getMessage());
            notifyService.markResult(logId, IKnowsNotifyService.LOG_FAILED, email, title, summary,
                    due.size(), e.getMessage());
            return false;
        }
    }

    /**
     * 待跟进投递查询
     * 注意 apply("ifnull(update_time, create_time) <= {0}") 用参数占位（{0}）而非字符串拼接，避免注入
     */
    private List<KnowsJobApplication> selectDue(Long userId, LocalDate today, int intervalDays, int idleDays) {
        Date todayDate = toDate(today);
        Date idleCutoff = toDate(today.minusDays(idleDays));
        Date remindCutoff = toDate(today.minusDays(intervalDays));
        return applicationMapper.selectList(new LambdaQueryWrapper<KnowsJobApplication>()
                .eq(KnowsJobApplication::getUserId, userId)
                // 终态不打扰（status 为空按"已投递"处理，与统计口径一致）
                .and(w -> w.isNull(KnowsJobApplication::getStatus)
                        .or().notIn(KnowsJobApplication::getStatus, TERMINAL_STATUS))
                // 到期/逾期  或  长期未更新
                .and(w -> w.and(x -> x.isNotNull(KnowsJobApplication::getNextDate)
                                .le(KnowsJobApplication::getNextDate, todayDate))
                        .or(x -> x.apply("ifnull(update_time, create_time) <= {0}", idleCutoff)))
                // 同一投递的提醒间隔
                .and(w -> w.isNull(KnowsJobApplication::getLastRemindAt)
                        .or().le(KnowsJobApplication::getLastRemindAt, remindCutoff))
                .orderByAsc(KnowsJobApplication::getNextDate)
                .last("LIMIT " + BATCH_LIMIT));
    }

    /**
     * 回写"已提醒"时间戳
     * 刻意**不更新 update_time**：停滞判定用的是 update_time，若提醒动作本身刷新它，
     * 下一轮就不再满足"停滞"条件，提醒会自我抑制 —— 这是很容易踩的坑。
     */
    private void markReminded(List<KnowsJobApplication> due) {
        List<Long> ids = new ArrayList<>(due.size());
        for (KnowsJobApplication a : due) {
            if (a.getApplicationId() != null) {
                ids.add(a.getApplicationId());
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        applicationMapper.update(null, new LambdaUpdateWrapper<KnowsJobApplication>()
                .in(KnowsJobApplication::getApplicationId, ids)
                .set(KnowsJobApplication::getLastRemindAt, new Date()));
    }

    /** 周报复盘（默认周日 20:00，cron 走配置）：只入队，由 Worker 逐用户消费生成 */
    @Scheduled(cron = "${knows.notify.weekly-cron:0 0 20 ? * SUN}")
    @SchedulerLock(name = KnowsLockNames.NOTIFY_WEEKLY_REPORTS,
            lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    public void sendWeeklyReports() {
        try {
            long start = System.currentTimeMillis();
            int enqueued = weeklyReportService.enqueueForAllEnabled();
            log.info("[周报] 任务入队完成 {} 份 耗时 {}ms (cron={})",
                    enqueued, System.currentTimeMillis() - start, weeklyCron);
        } catch (Exception e) {
            log.error("[周报] 任务异常", e);
        }
    }

    // ------------------------------------------------------------------
    // 邮件内容组装
    // ------------------------------------------------------------------

    private List<KnowsMailTemplate.ReminderItem> buildItems(List<KnowsJobApplication> due, LocalDate today) {
        Map<String, String> labels = statusLabels();
        List<KnowsMailTemplate.ReminderItem> items = new ArrayList<>(due.size());
        for (KnowsJobApplication a : due) {
            String status = a.getStatus() == null ? "0" : a.getStatus();
            Date last = a.getUpdateTime() == null ? a.getCreateTime() : a.getUpdateTime();
            String idleText = "";
            if (last != null) {
                long days = ChronoUnit.DAYS.between(
                        last.toInstant().atZone(ZoneId.systemDefault()).toLocalDate(), today);
                idleText = "已停滞 " + Math.max(0, days) + " 天";
            }
            boolean overdue = a.getNextDate() != null
                    && a.getNextDate().toInstant().atZone(ZoneId.systemDefault()).toLocalDate().isBefore(today);
            items.add(new KnowsMailTemplate.ReminderItem(
                    a.getCompanyName(),
                    a.getPositionName(),
                    labels.getOrDefault(status, status),
                    a.getApplyDate() == null ? "" : a.getApplyDate().toString(),
                    idleText,
                    a.getNextAction(),
                    a.getNextDate() == null ? "" : a.getNextDate().toString(),
                    overdue));
        }
        return items;
    }

    private String summarize(List<KnowsJobApplication> due) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(due.size(), 3);
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(due.get(i).getCompanyName());
        }
        if (due.size() > limit) {
            sb.append(" 等 ").append(due.size()).append(" 条");
        }
        return sb.toString();
    }

    /** 状态码 → 字典标签（标签单一来源是 sys_dict_data） */
    private Map<String, String> statusLabels() {
        Map<String, String> labels = new HashMap<>();
        try {
            List<SysDictData> dict = dictDataMapper.selectDictDataByType(DICT_APPLY_STATUS);
            for (SysDictData d : dict) {
                labels.put(d.getDictValue(), d.getDictLabel());
            }
        } catch (Exception e) {
            log.warn("[投递提醒] 读取状态字典失败，回退状态码: {}", e.getMessage());
        }
        return labels;
    }

    private int safe(Integer value, int defaultValue) {
        return value == null || value <= 0 ? defaultValue : value;
    }

    private Date toDate(LocalDate date) {
        return Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }
}
