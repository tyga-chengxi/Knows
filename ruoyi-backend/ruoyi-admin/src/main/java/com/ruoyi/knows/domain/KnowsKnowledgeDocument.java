package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * M2 RAG 知识文档主表实体（对应 knows_knowledge_document）。
 *
 * <p>文档与切片分层：上传或 CRUD 先落文档元数据与原文对象键，由异步任务切片、
 * 向量化并写入 Qdrant 后原子置为 {@link #STATUS_READY}；中途失败绝不半可见。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_knowledge_document")
public class KnowsKnowledgeDocument extends KnowsBaseEntity {

    public static final String STATUS_UPLOADED = "UPLOADED";
    public static final String STATUS_PROCESSING = "PROCESSING";
    public static final String STATUS_READY = "READY";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_DELETED = "DELETED";

    @TableId(type = IdType.AUTO)
    private Long docId;

    /** 归属用户ID */
    private Long ownerId;

    /** 文档标题 */
    private String title;

    /** 逗号分隔标签（受标签位掩码管控） */
    private String tags;

    /** 来源说明 */
    private String source;

    /** 是否公开（0私有 1公开） */
    private String isPublic;

    /** 关联职业ID（NULL=通用） */
    private Long careerId;

    /** 对象存储桶 */
    private String sourceBucket;

    /** 原文对象键 */
    private String sourceObjectKey;

    /** 对象存储提供者（local/minio） */
    private String sourceStorageProvider;

    /** 原文件名 */
    private String sourceFileName;

    /** 文件类型（pdf/docx/txt/md） */
    private String sourceFileType;

    /** 文件大小（字节） */
    private Long sourceFileSize;

    /** 文件 SHA-256 */
    private String sourceFileHash;

    /** UPLOADED/PROCESSING/READY/FAILED/DELETED */
    private String status;

    /** 文档版本号（重试/更新递增，防旧任务覆盖） */
    private Integer version;

    /** 当前 READY 切片数 */
    private Integer chunkCount;

    /** 向量化模型 */
    private String embeddingModel;

    /** 向量版本 */
    private String embeddingVersion;

    /** 入库失败错误码 */
    private String errorCode;

    /** 入库失败原因 */
    private String errorMsg;
}
