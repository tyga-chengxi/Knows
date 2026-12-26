package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * M2 Qdrant 集合版本与切流状态实体（对应 knows_rag_collection_state）。
 *
 * <p>支撑全量重建时新建版本集合（如 knows_chunks_v2）、对账通过后原子切换 alias，
 * 并保留旧版本集合记录作为回滚窗口。</p>
 */
@Data
@TableName("knows_rag_collection_state")
public class KnowsRagCollectionState implements Serializable {

    private static final long serialVersionUID = 1L;

    /** Qdrant 物理集合名（主键，如 knows_chunks_v1） */
    @TableId(type = IdType.INPUT)
    private String collectionName;

    /** Qdrant 激活别名（默认 knows_chunks_active） */
    private String aliasName;

    /** 向量模型名 */
    private String embeddingModel;

    /** 向量维度 */
    private Integer vectorDim;

    /** 距离度量（默认 Cosine） */
    private String distanceMetric;

    /** 是否当前激活集合（0否 1是） */
    private Integer isActive;

    /** 最近对账点数 */
    private Long pointCount;

    /** 最近切流时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date switchedAt;

    /** 创建时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    /** 更新时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
