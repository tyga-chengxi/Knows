package com.ruoyi.knows.domain.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 简历列表/详情 VO：简历基本信息 + 最新一次分析结果
 * （列表查询不回填 rawText，仅详情回填，避免大字段拖累分页）
 *
 * @author ruoyi
 */
@Data
public class KnowsResumeVo {

    private Long resumeId;

    /** 简历展示名 */
    private String resumeName;

    /** 原始文件名 */
    private String fileName;

    /** 文件类型（pdf/docx/txt/md） */
    private String fileType;

    /** 文件大小（字节） */
    private Long fileSize;

    /** 解析文本字符数 */
    private Integer textLength;

    /** 最新分析ID（从未分析为 null） */
    private Long analysisId;

    /** 最新分析状态（0解析中 1已生成 2失败；从未分析为 null） */
    private String analysisStatus;

    /** 最新分析：综合评分 */
    private BigDecimal score;

    /** 最新分析：技能标签（逗号分隔） */
    private String skillTags;

    /** 最新分析：Markdown 体检报告 */
    private String report;

    /** 最新分析：失败原因 */
    private String analysisError;

    /** 最新分析：目标岗位方向ID */
    private Long targetCareerId;

    /** 最新分析：目标岗位方向名称（批量回填，可能为 null） */
    private String targetCareerName;

    /** 解析全文（仅详情接口回填） */
    private String rawText;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    /** 更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
