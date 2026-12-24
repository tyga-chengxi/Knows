package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 简历分析实体（一次分析一行，同一简历可多次分析保留历史，列表取最新）
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_resume_analysis")
public class KnowsResumeAnalysis extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long analysisId;

    private Long resumeId;

    /** 归属用户ID（冗余，便于行级过滤） */
    private Long userId;

    /** 目标岗位方向（职业ID，可空） */
    private Long targetCareerId;

    /** 目标岗位JD原文（可空，用于匹配度分析） */
    private String targetJd;

    /** 状态（0解析中 1已生成 2失败） */
    private String status;

    /** 简历综合评分（1~10，一位小数） */
    private BigDecimal score;

    /** Markdown 体检报告 */
    private String report;

    /** 技能标签（逗号分隔） */
    private String skillTags;

    /** 失败原因（status=2时） */
    private String errorMsg;

    /** 生成模型（如 qwen-max） */
    private String modelName;

    /** 本次消耗token数 */
    private Integer tokenUsage;
}
