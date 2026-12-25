package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsMailSender;
import com.ruoyi.knows.common.KnowsMailTemplate;
import com.ruoyi.knows.common.logging.LogMasker;
import com.ruoyi.knows.domain.KnowsNotifyLog;
import com.ruoyi.knows.domain.KnowsNotifySetting;
import com.ruoyi.knows.mapper.KnowsNotifyLogMapper;
import com.ruoyi.knows.mapper.KnowsNotifySettingMapper;
import com.ruoyi.knows.service.IKnowsNotifyService;
import com.ruoyi.system.mapper.SysUserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 消息通知服务实现
 *
 * 关键点：
 *   1) 收件邮箱优先取 email_override，其次 sys_user.email —— 注册流程不采集邮箱，所以必须显式校验，
 *      并在为空时给出"去个人中心补邮箱"的可读提示，而不是静默不发；
 *   2) 发信日志用唯一键 (user_id, notify_type, biz_key) 先占位再发送：
 *      并发/重复触发时只有一个调用能插入成功，另一个直接跳过 —— 从根上避免重复发信；
 *   3) 通道未配置（MAIL_USERNAME 为空）不抛异常、不阻断任务，落 NO_CONFIG 状态，配置好后可重试。
 *
 * @author ruoyi
 */
@Slf4j
@Service
public class KnowsNotifyServiceImpl implements IKnowsNotifyService {

    /** 默认提醒间隔（天） */
    private static final int DEFAULT_INTERVAL_DAYS = 2;
    /** 默认停滞天数阈值 */
    private static final int DEFAULT_IDLE_DAYS = 4;
    /** 邮箱格式（与注册侧一致的宽松校验） */
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private final KnowsNotifySettingMapper settingMapper;
    private final KnowsNotifyLogMapper logMapper;
    private final SysUserMapper sysUserMapper;
    private final KnowsMailSender mailSender;

    public KnowsNotifyServiceImpl(KnowsNotifySettingMapper settingMapper,
                                  KnowsNotifyLogMapper logMapper,
                                  SysUserMapper sysUserMapper,
                                  KnowsMailSender mailSender) {
        this.settingMapper = settingMapper;
        this.logMapper = logMapper;
        this.sysUserMapper = sysUserMapper;
        this.mailSender = mailSender;
    }

    @Override
    public KnowsNotifySetting getSetting(Long userId) {
        KnowsNotifySetting setting = settingMapper.selectOne(new LambdaQueryWrapper<KnowsNotifySetting>()
                .eq(KnowsNotifySetting::getUserId, userId));
        return setting != null ? setting : defaultSetting(userId);
    }

    @Override
    public void saveSetting(KnowsNotifySetting setting) {
        Long userId = SecurityUtils.getUserId();
        setting.setUserId(userId);
        boolean weeklyOn = "1".equals(setting.getWeeklyEnabled());
        boolean remindOn = "1".equals(setting.getReminderEnabled());

        // 规范参数：间隔与阈值给上下界，防前端传入异常值
        setting.setReminderIntervalDays(clamp(setting.getReminderIntervalDays(), 1, 30, DEFAULT_INTERVAL_DAYS));
        setting.setIdleDaysThreshold(clamp(setting.getIdleDaysThreshold(), 1, 60, DEFAULT_IDLE_DAYS));
        setting.setEmailOverride(StringUtils.isBlank(setting.getEmailOverride())
                ? "" : setting.getEmailOverride().trim());

        if (StringUtils.isNotBlank(setting.getEmailOverride())
                && !EMAIL_PATTERN.matcher(setting.getEmailOverride()).matches()) {
            throw new ServiceException("收件邮箱格式不正确");
        }
        // 开启任一类通知时，必须能解析出收件邮箱（否则任务只会静默跳过）
        if (weeklyOn || remindOn) {
            String email = resolveEmail(setting);
            if (StringUtils.isBlank(email)) {
                throw new ServiceException("请先填写收件邮箱（可在「个人中心 → 基本资料」维护账号邮箱，或在此填写专用收件邮箱）");
            }
        }

        KnowsNotifySetting existing = settingMapper.selectOne(new LambdaQueryWrapper<KnowsNotifySetting>()
                .eq(KnowsNotifySetting::getUserId, userId));
        if (existing == null) {
            setting.setSettingId(null);
            settingMapper.insert(setting);
        } else {
            setting.setSettingId(existing.getSettingId());
            settingMapper.updateById(setting);
        }
        log.info("[通知设置] 保存成功 userId={} 周报={} 提醒={}", userId, setting.getWeeklyEnabled(), setting.getReminderEnabled());
    }

    @Override
    public String resolveEmail(KnowsNotifySetting setting) {
        if (setting == null) {
            return "";
        }
        if (StringUtils.isNotBlank(setting.getEmailOverride())) {
            return setting.getEmailOverride().trim();
        }
        if (setting.getUserId() == null) {
            return "";
        }
        SysUser user = sysUserMapper.selectUserById(setting.getUserId());
        return user == null || user.getEmail() == null ? "" : user.getEmail().trim();
    }

    @Override
    public void sendTestMail(Long userId) {
        KnowsNotifySetting setting = getSetting(userId);
        String email = resolveEmail(setting);
        if (StringUtils.isBlank(email)) {
            throw new ServiceException("未找到收件邮箱，请先填写邮箱后再试");
        }
        if (!mailSender.isConfigured()) {
            throw new ServiceException("邮件通道未配置（缺少 MAIL_USERNAME/MAIL_PASSWORD 环境变量），无法发送");
        }
        String subject = "【Knows】邮件通知测试";
        String html = KnowsMailTemplate.wrap("邮件通知测试",
                "<p style=\"margin:0 0 12px;\">这是一封测试邮件，说明 Knows 的邮件通道已配置成功。</p>"
                        + "<p style=\"margin:0;color:#86909c;font-size:12px;\">收到此邮件即代表：周报复盘与投递跟进提醒可以正常送达。</p>");
        try {
            mailSender.sendHtml(email, subject, html);
        } catch (Exception e) {
            log.warn("[通知] 测试邮件发送失败 to={} err={}", LogMasker.maskEmail(email), e.getMessage());
            throw new ServiceException("发送失败：" + e.getMessage());
        }
    }

    @Override
    public List<KnowsNotifyLog> recentLogs(Long userId, int limit) {
        int n = limit <= 0 ? 20 : Math.min(limit, 100);
        return logMapper.selectList(new LambdaQueryWrapper<KnowsNotifyLog>()
                .eq(KnowsNotifyLog::getUserId, userId)
                .orderByDesc(KnowsNotifyLog::getLogId)
                .last("LIMIT " + n));
    }

    @Override
    public List<KnowsNotifySetting> listEnabled(String notifyType) {
        LambdaQueryWrapper<KnowsNotifySetting> wrapper = new LambdaQueryWrapper<KnowsNotifySetting>()
                .eq(KnowsNotifySetting::getStatus, "0");
        if (TYPE_WEEKLY.equals(notifyType)) {
            wrapper.eq(KnowsNotifySetting::getWeeklyEnabled, "1");
        } else {
            wrapper.eq(KnowsNotifySetting::getReminderEnabled, "1");
        }
        return settingMapper.selectList(wrapper);
    }

    @Override
    public Long claim(Long userId, String notifyType, String bizKey) {
        KnowsNotifyLog existing = logMapper.selectOne(new LambdaQueryWrapper<KnowsNotifyLog>()
                .eq(KnowsNotifyLog::getUserId, userId)
                .eq(KnowsNotifyLog::getNotifyType, notifyType)
                .eq(KnowsNotifyLog::getBizKey, bizKey));
        if (existing == null) {
            KnowsNotifyLog row = new KnowsNotifyLog();
            row.setUserId(userId);
            row.setNotifyType(notifyType);
            row.setBizKey(bizKey);
            row.setStatus(LOG_PENDING);
            row.setAttempt(1);
            row.setTitle("");
            row.setSummary("");
            row.setTargetCount(0);
            row.setEmail("");
            row.setCreateTime(new Date());
            row.setUpdateTime(new Date());
            try {
                logMapper.insert(row);
                return row.getLogId();
            } catch (DuplicateKeyException e) {
                // 并发抢占：另一个实例已插入同一业务键 → 本轮交给他
                log.info("[通知] 业务键已被占用，跳过本轮 userId={} type={} key={}", userId, notifyType, bizKey);
                return null;
            }
        }
        // 允许重试的只有「失败」与「通道未配置」，且未超尝试上限
        boolean retryable = LOG_FAILED.equals(existing.getStatus()) || LOG_NO_CONFIG.equals(existing.getStatus());
        int attempt = existing.getAttempt() == null ? 0 : existing.getAttempt();
        if (!retryable || attempt >= MAX_ATTEMPT) {
            return null;
        }
        logMapper.update(null, new LambdaUpdateWrapper<KnowsNotifyLog>()
                .eq(KnowsNotifyLog::getLogId, existing.getLogId())
                .set(KnowsNotifyLog::getStatus, LOG_PENDING)
                .set(KnowsNotifyLog::getAttempt, attempt + 1)
                .set(KnowsNotifyLog::getUpdateTime, new Date()));
        return existing.getLogId();
    }

    @Override
    public void markResult(Long logId, String status, String email, String title, String summary,
                           int targetCount, String errorMsg) {
        if (logId == null) {
            return;
        }
        try {
            logMapper.update(null, new LambdaUpdateWrapper<KnowsNotifyLog>()
                    .eq(KnowsNotifyLog::getLogId, logId)
                    .set(KnowsNotifyLog::getStatus, status)
                    .set(KnowsNotifyLog::getEmail, email == null ? "" : email)
                    .set(KnowsNotifyLog::getTitle, truncate(title, 200))
                    .set(KnowsNotifyLog::getSummary, truncate(summary, 500))
                    .set(KnowsNotifyLog::getTargetCount, targetCount)
                    .set(KnowsNotifyLog::getErrorMsg, truncate(errorMsg, 500))
                    .set(KnowsNotifyLog::getSentAt, LOG_SENT.equals(status) ? new Date() : null)
                    .set(KnowsNotifyLog::getUpdateTime, new Date()));
        } catch (Exception e) {
            log.warn("[通知] 日志回写失败 logId={}: {}", logId, e.getMessage());
        }
    }

    private KnowsNotifySetting defaultSetting(Long userId) {
        KnowsNotifySetting setting = new KnowsNotifySetting();
        setting.setUserId(userId);
        setting.setWeeklyEnabled("0");
        setting.setReminderEnabled("0");
        setting.setReminderIntervalDays(DEFAULT_INTERVAL_DAYS);
        setting.setIdleDaysThreshold(DEFAULT_IDLE_DAYS);
        setting.setEmailOverride("");
        setting.setStatus("0");
        return setting;
    }

    private int clamp(Integer value, int min, int max, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        return Math.max(min, Math.min(max, value));
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() > max ? text.substring(0, max) : text;
    }
}
