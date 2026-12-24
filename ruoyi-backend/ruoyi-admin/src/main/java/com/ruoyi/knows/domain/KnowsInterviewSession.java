package com.ruoyi.knows.domain;
/**
 * @描述: 会话实体
 * @作者: 太馨元
 * @创建时间: 2026/8/3 10:16
 */
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

@Data
@TableName("knows_interview_session")
public class KnowsInterviewSession {

    /** 会话ID（UUID无连符，手动赋值，非自增） */
    @TableId(type = IdType.INPUT)
    private String sessionId;

    /** 用户ID */
    private Long userId;

    /** 职业ID（快照） */
    private Long careerId;

    /** 面试难度（快照） */
    private Integer difficultyLevel;

    /** 职业名称（快照） */
    private String careerName;

    /** 面试官名称（快照） */
    private String interviewerName;

    /** 面试官ID（快照，取 personality/pressureMode/followupFrequency） */
    private Long interviewerId;

    /** 关联简历ID（快照，可空；由简历分析结果注入面试问题预测） */
    private Long resumeId;

    /** 简历摘要（快照，注入角色Prompt用，≤1200字；创建会话时生成，异步线程只读） */
    private String resumeSummary;

    /** 长期记忆段（快照，≤500字；创建会话时按用户+职业取一次，避免每轮查库与写放大） */
    private String memorySnippet;

    /** 面试官角色ID（阶段3起弃用，保留列置null） */
    private Long roleId;

    /** 面试类型（0标准面试 1专项刷题 2自由对话） */
    private String interviewType;

    /** 状态（0进行中 1已结束 2已归档） */
    private String status;

    /** 总对话轮数 */
    private Integer totalRounds;

    /** 面试总分 */
    private BigDecimal scoreTotal;

    /** 综合评价 */
    private String evaluation;

    /** 开始时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date startedAt;

    /** 结束时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date endedAt;

    /** 归档时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date archivedAt;

    private String createBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    private String updateBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}