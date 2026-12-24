package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * RAG 检索评测用例
 *
 * 期望标注二选一：expectedKnowledgeId（精确标注，人工看过库后填）优先；
 * 否则用 expectedKeyword（弱标注：命中片段文本含该关键词即算命中）；两者皆空 → 记为无效用例不参与指标。
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_rag_eval_case")
public class KnowsRagEvalCase extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long caseId;

    /** 查询语句（模拟候选人提问） */
    private String queryText;

    /** 期望命中的知识ID（精确标注） */
    private Long expectedKnowledgeId;

    /** 期望命中的关键词（弱标注） */
    private String expectedKeyword;

    /** 职业方向过滤（NULL=不过滤） */
    private Long careerId;

    /** 主题分组（便于按主题看召回缺口） */
    private String topic;

    /** 状态（0启用 1停用） */
    private String status;
}
