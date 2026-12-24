package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 知识向量索引（knows_knowledge_vector，方案A）
 * 一行对应 knows_knowledge 一条分片块，存 text-embedding-v3 归一化向量（byte[]）。
 * 不继承 KnowsBaseEntity：本表无 create_by/del_flag 列；删除为物理删（主表删除是逻辑删 del_flag）。
 *
 * @author 太馨元
 */
@Data
@TableName("knows_knowledge_vector")
public class KnowsKnowledgeVector {

    @TableId(type = IdType.INPUT)
    private Long knowledgeId;

    /** 归一化 float32 向量（小端序 byte[]，编解码见 com.ruoyi.knows.service.rag.VectorCodec） */
    private byte[] embedding;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
