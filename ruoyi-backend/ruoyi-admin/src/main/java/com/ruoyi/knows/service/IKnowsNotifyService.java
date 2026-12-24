package com.ruoyi.knows.service;

import com.ruoyi.knows.domain.KnowsNotifyLog;
import com.ruoyi.knows.domain.KnowsNotifySetting;

import java.util.List;

/**
 * 消息通知服务（用户设置 / 收件邮箱解析 / 发信占位与结果回写）
 *
 * 三类职责：
 *   1) 用户自助开关（opt-in，默认全关）；
 *   2) 收件邮箱解析（email_override 优先，其次 sys_user.email）；
 *   3) 发信日志的"占位—回写"：先以唯一键抢占再发信，避免重复发送，同时保留失败重试。
 *
 * 与 soul_chat 的差异（刻意的）：那边是"发送成功后才写 reminded_at"，多实例下两个实例会各发一封；
 * 这里是先占位后发送，并把每次尝试与结果落成可查询的日志行。
 *
 * @author ruoyi
 */
public interface IKnowsNotifyService {

    /** 通知类型：投递跟进提醒 */
    String TYPE_REMIND = "0";
    /** 通知类型：周报 */
    String TYPE_WEEKLY = "1";

    /** 日志状态：占位中 */
    String LOG_PENDING = "0";
    /** 日志状态：已发送 */
    String LOG_SENT = "1";
    /** 日志状态：发送失败 */
    String LOG_FAILED = "2";
    /** 日志状态：通道未配置（未设置 MAIL_USERNAME） */
    String LOG_NO_CONFIG = "3";
    /** 日志状态：无数据跳过 */
    String LOG_SKIPPED = "4";

    /** 失败/未配置的重试上限（超过则不再重试，避免无限重试刷爆 SMTP） */
    int MAX_ATTEMPT = 3;

    /** 当前用户设置（不存在时返回默认值对象，不落库） */
    KnowsNotifySetting getSetting(Long userId);

    /** 保存设置（首次创建 / 更新），启用时校验收件邮箱 */
    void saveSetting(KnowsNotifySetting setting);

    /** 解析收件邮箱（email_override 优先，其次 sys_user.email）；返回空串表示不可发信 */
    String resolveEmail(KnowsNotifySetting setting);

    /** 立即试发一封测试邮件（验证 SMTP 是否通） */
    void sendTestMail(Long userId);

    /** 本人最近的通知记录（站内可查） */
    List<KnowsNotifyLog> recentLogs(Long userId, int limit);

    /** 已开启某类通知的用户设置列表（定时任务用） */
    List<KnowsNotifySetting> listEnabled(String notifyType);

    /**
     * 发信占位（防重）：插入成功返回日志ID；已被占用返回 null
     * 允许重试的情形：既有记录为「失败」或「通道未配置」且 attempt 未超上限
     */
    Long claim(Long userId, String notifyType, String bizKey);

    /** 回写发送结果（状态/收件人/主题/摘要/条数/失败原因） */
    void markResult(Long logId, String status, String email, String title, String summary,
                    int targetCount, String errorMsg);
}
