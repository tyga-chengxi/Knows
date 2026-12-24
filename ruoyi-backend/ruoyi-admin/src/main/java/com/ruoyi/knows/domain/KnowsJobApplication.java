package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.common.annotation.Excel;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 秋招投递日志实体
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_job_application")
public class KnowsJobApplication extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    @Excel(name = "记录ID")
    private Long applicationId;

    /** 归属用户ID（服务端强制赋值） */
    private Long userId;

    @Excel(name = "公司名称")
    private String companyName;

    @Excel(name = "投递岗位")
    private String positionName;

    @Excel(name = "城市")
    private String city;

    /** 投递渠道（字典 knows_apply_channel） */
    @Excel(name = "投递渠道", readConverterExp = "0=官网,1=内推,2=BOSS直聘,3=牛客,4=猎聘,5=其他")
    private String channel;

    /** 进度状态（字典 knows_apply_status） */
    @Excel(name = "进度状态", readConverterExp = "0=已投递,1=笔试,2=一面,3=二面,4=三面,5=HR面,6=Offer,7=已挂,8=已放弃")
    private String status;

    @Excel(name = "投递日期", dateFormat = "yyyy-MM-dd")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private Date applyDate;

    @Excel(name = "薪资范围")
    private String salaryRange;

    @Excel(name = "岗位链接", width = 40)
    private String jobLink;

    /** 岗位JD原文 */
    private String jdText;

    /** 关联简历ID（可空） */
    private Long resumeId;

    @Excel(name = "下一步")
    private String nextAction;

    @Excel(name = "跟进日期", dateFormat = "yyyy-MM-dd")
    @JsonFormat(pattern = "yyyy-MM-dd")
    private Date nextDate;

    /**
     * 最近一次提醒发送时间（提醒节流用：同一投递间隔 N 天才再次提醒）
     * 注意：提醒任务回写本字段时**不更新 update_time** —— 停滞判定以 update_time 为基准，
     * 若提醒动作刷新它，下一轮就不再满足"停滞"条件，提醒会自我抑制。
     */
    private Date lastRemindAt;

    /** 状态变更时的进度备注（非持久化字段，仅用于写入事件时间线 note） */
    @TableField(exist = false)
    private String eventNote;
}
