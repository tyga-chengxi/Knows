package com.ruoyi.knows.domain.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.knows.domain.KnowsChatRecord;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 面试复盘详情 VO：会话信息 + 面试官名称 + 全量打分问答
 *
 * @author ruoyi
 */
@Data
public class KnowsReviewVo {

    /** 会话ID */
    private String sessionId;

    /** 面试官角色ID */
    private Long roleId;

    /** 面试官名称 */
    private String roleName;

    /** 面试官ID（快照） */
    private Long interviewerId;

    /** 面试官名称（快照） */
    private String interviewerName;

    /** 职业ID（快照） */
    private Long careerId;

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

    /** 总结异步状态：NONE=未开始/无需 / RUNNING=生成中 / DONE=已完成 / FAILED=生成失败可重试（后端结束接口立即返回，总结异步进行） */
    private String summarizeStatus;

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

    /** 全量问答记录（按轮序+记录序） */
    private List<KnowsChatRecord> messages;
}
