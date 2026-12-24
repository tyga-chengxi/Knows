package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 用户周报复盘
 * 唯一键 (user_id, week_key) 即「一周只发一次」的发信抢占点
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_weekly_report")
public class KnowsWeeklyReport extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long reportId;

    private Long userId;

    /** 周标识（ISO 周，如 2026-W38） */
    private String weekKey;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private Date weekStart;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private Date weekEnd;

    /** 本周统计快照（面试场次/评分/投递进展），落库便于报表页展示与复盘 */
    private String statJson;

    /** AI 复盘报告（Markdown） */
    private String report;

    /** 生成状态（0生成中 1已生成 2失败 3无数据跳过） */
    private String status;

    /** 邮件状态（0未发 1已发 2发送失败 3通道未配置） */
    private String emailStatus;

    private String errorMsg;

    private Integer tokenUsage;

    private String modelName;
}
