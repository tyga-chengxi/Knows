package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * RAG 检索评测用例（支持 NORMAL / NO_ANSWER / FORBIDDEN / CHITCHAT 四类用例）。
 *
 * <p>NORMAL 用例期望标注优先级：expectedChunkIds → expectedDocIds → expectedKnowledgeId → expectedKeyword；
 * 全部为空则记为无效用例不参与指标计算。</p>
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_rag_eval_case")
public class KnowsRagEvalCase extends KnowsBaseEntity {

    public static final String CASE_TYPE_NORMAL = "NORMAL";
    public static final String CASE_TYPE_NO_ANSWER = "NO_ANSWER";
    public static final String CASE_TYPE_FORBIDDEN = "FORBIDDEN";
    public static final String CASE_TYPE_CHITCHAT = "CHITCHAT";

    @TableId(type = IdType.AUTO)
    private Long caseId;

    /** 查询语句（模拟候选人提问） */
    private String queryText;

    /** 期望命中的知识ID（旧版精确标注，向后兼容） */
    private Long expectedKnowledgeId;

    /** 期望命中的关键词（弱标注） */
    private String expectedKeyword;

    /** 职业方向过滤（NULL=不过滤） */
    private Long careerId;

    /** 主题分组（便于按主题看召回缺口） */
    private String topic;

    /** 用例类型：NORMAL / NO_ANSWER / FORBIDDEN / CHITCHAT */
    @TableField("case_type")
    private String caseType;

    /** 期望命中的文档ID列表（逗号分隔） */
    @TableField("expected_doc_ids")
    private String expectedDocIds;

    /** 期望命中的切片ID列表（逗号分隔） */
    @TableField("expected_chunk_ids")
    private String expectedChunkIds;

    /** 固定评测语料版本 */
    @TableField("corpus_version")
    private String corpusVersion;

    /** 状态（0启用 1停用） */
    private String status;
}
