package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * RAG 检索评测报表（每次运行一行，用于「改前/改后」对照）
 * 不继承 KnowsBaseEntity：报表为追加型记录，无逻辑删除需求
 *
 * @author ruoyi
 */
@Data
@TableName("knows_rag_eval_report")
public class KnowsRagEvalReport {

    @TableId(type = IdType.AUTO)
    private Long reportId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date runAt;

    /** 评测取前N条 */
    private Integer topN;

    /** 候选窗口（≤0 表示不限，用于复现改造前行为） */
    private Integer candidateLimit;

    /** 是否启用重排 */
    private Integer useRerank;

    private Integer caseTotal;

    private Integer caseInvalid;

    /** Top1 命中率 */
    private BigDecimal hitAt1;

    /** TopN 命中率（召回率） */
    private BigDecimal recallAtN;

    /** 平均倒数排名 */
    private BigDecimal mrr;

    private BigDecimal avgMs;

    private Integer p95Ms;

    /** 逐用例明细 JSON */
    private String detailJson;

    /** 执行人 */
    private String operator;

    private String remark;
}
