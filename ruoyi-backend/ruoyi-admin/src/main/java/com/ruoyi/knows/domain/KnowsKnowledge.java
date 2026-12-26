package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_knowledge")
public class KnowsKnowledge extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long knowledgeId;

    private String title;

    private String content;

    private String tags;

    private String vectorId;

    private String source;

    private String status;

    /** 归属用户ID（服务端强制赋值） */
    private Long userId;

    /** 关联职业ID（空=通用知识） */
    private Long careerId;

    /** 是否公开（0私密 1公开） */
    private String isPublic;

    /** 知识原文对象键（空=未归档原文） */
    private String sourceObjectKey;

    /** 知识原文文件名 */
    private String sourceFileName;

    /** 知识原文文件类型（pdf/docx/txt/md） */
    private String sourceFileType;

    /** 知识原文文件大小（字节） */
    private Long sourceFileSize;

    /** 知识原文 SHA-256（64位十六进制） */
    private String sourceFileHash;

    /** 知识原文存储提供者（local/minio） */
    private String sourceStorageProvider;
}
