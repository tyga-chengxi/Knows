package com.ruoyi.knows.domain.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 历史会话列表 VO（含面试官名称）
 *
 * @author ruoyi
 */
@Data
public class KnowsSessionVo {

    /** 会话ID */
    private String sessionId;

    /** 面试官角色ID */
    private Long roleId;

    /** 面试官名称（关联 knows_role） */
    private String roleName;

    /** 职业名称（快照） */
    private String careerName;

    /** 面试难度（快照） */
    private Integer difficultyLevel;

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

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;
}
