package com.ruoyi.knows.config;

import java.util.List;

/**
 * M1 ShedLock 锁名唯一常量表（与执行计划 3.5 对齐）。
 *
 * <p>锁名全局唯一，避免不同任务共用锁名造成互相阻塞；表中一致性由 L1 测试守卫。
 * 调度真源为 {@code @Scheduled + ShedLock}，不启用 Quartz sys_job 执行。</p>
 */
public final class KnowsLockNames {

    /** 投递跟进提醒（60s，lockAtMostFor PT2M / lockAtLeastFor PT10S） */
    public static final String NOTIFY_FOLLOW_UP_REMINDERS = "knows.notify.followUpReminders";
    /** 周报复盘（weekly-cron，PT10M / PT1M） */
    public static final String NOTIFY_WEEKLY_REPORTS = "knows.notify.weeklyReports";
    /** ASR 临时音频清理（每日 02:00，PT30M / PT1M） */
    public static final String ASR_TEMP_CLEAN = "knows.asrTempFileClean";
    /** 闲置会话归档（每日 03:00，PT30M / PT1M） */
    public static final String SESSION_ARCHIVE = "knows.sessionArchive";
    /** 队列 Outbox relay（2s，PT15S / PT1S） */
    public static final String QUEUE_OUTBOX_RELAY = "knows.queue.outboxRelay";
    /** 队列重试/租约恢复（10s，PT30S / PT1S） */
    public static final String QUEUE_RECOVERY = "knows.queue.recovery";
    /** M2 RAG MySQL-Qdrant 定期对账（每日 04:00，PT30M / PT1M） */
    public static final String RAG_RECONCILE = "knows.rag.reconcile";
    /** M2 回合历史事件清理（每日 04:30，PT20M / PT1M） */
    public static final String TURN_EVENT_CLEAN = "knows.turn.eventClean";

    /** M1 既有全部锁名（保留 6 项以兼容既有 L1 守卫测试） */
    public static final List<String> ALL = List.of(
            NOTIFY_FOLLOW_UP_REMINDERS,
            NOTIFY_WEEKLY_REPORTS,
            ASR_TEMP_CLEAN,
            SESSION_ARCHIVE,
            QUEUE_OUTBOX_RELAY,
            QUEUE_RECOVERY
    );

    /** M1 + M2 全部锁名（用于全局唯一性与长度守卫） */
    public static final List<String> ALL_LOCKS = List.of(
            NOTIFY_FOLLOW_UP_REMINDERS,
            NOTIFY_WEEKLY_REPORTS,
            ASR_TEMP_CLEAN,
            SESSION_ARCHIVE,
            QUEUE_OUTBOX_RELAY,
            QUEUE_RECOVERY,
            RAG_RECONCILE,
            TURN_EVENT_CLEAN
    );

    private KnowsLockNames() {
    }
}
