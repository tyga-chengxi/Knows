package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * M2 RAG 知识切片表实体（对应 knows_knowledge_chunk，含 ngram FULLTEXT 索引）。
 *
 * <p>{@code chunkId} 与 Qdrant {@code point_id} 一一对应；正文完整落库（不截断 200 字），
 * 检索端经 MySQL 二次权限复核后按字符预算拼装 Prompt。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_knowledge_chunk")
public class KnowsKnowledgeChunk extends KnowsBaseEntity {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_EMBEDDED = "EMBEDDED";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_DELETED = "DELETED";

    @TableId(type = IdType.AUTO)
    private Long chunkId;

    /** 所属文档ID */
    private Long docId;

    /** 兼容旧 knows_knowledge.knowledge_id（可空唯一） */
    private Long legacyKnowledgeId;

    /** 文档内切片序号（从 0 开始） */
    private Integer chunkIndex;

    /** 切片标题（含标题层级） */
    private String title;

    /** 切片完整正文（mediumtext，不截断 200 字） */
    private String content;

    /** 字符数 */
    private Integer charCount;

    /** 估算 Token 数 */
    private Integer tokenCount;

    /** 正文 SHA-256（64 位十六进制） */
    private String contentHash;

    /** PENDING/EMBEDDED/READY/FAILED/DELETED */
    private String status;

    /** 向量模型 */
    private String embeddingModel;

    /** 向量版本 */
    private String embeddingVersion;

    /** 所在 Qdrant 物理集合名 */
    private String qdrantCollection;
}
