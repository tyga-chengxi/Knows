package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户消息通知设置（opt-in：默认全关，用户主动开启后才发信）
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_notify_setting")
public class KnowsNotifySetting extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long settingId;

    /** 归属用户ID */
    private Long userId;

    /** 周报开关（0关 1开） */
    private String weeklyEnabled;

    /** 投递跟进提醒开关（0关 1开） */
    private String reminderEnabled;

    /** 同一投递的提醒间隔天数（默认2） */
    private Integer reminderIntervalDays;

    /** 投递状态停滞多少天后纳入提醒（默认4） */
    private Integer idleDaysThreshold;

    /** 收件邮箱覆盖（空=用 sys_user.email） */
    private String emailOverride;

    /** 状态（0正常 1停用） */
    private String status;
}
