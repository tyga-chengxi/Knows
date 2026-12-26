package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 简历实体：原文件私有目录落盘 + 解析全文入库（重新分析复用，免二次上传）
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_resume")
public class KnowsResume extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long resumeId;

    /** 归属用户ID（服务端强制赋值） */
    private Long userId;

    /** 简历展示名（默认取原文件名） */
    private String resumeName;

    /** 原始文件名 */
    private String fileName;

    /** 存储相对路径（对象键/历史本地相对路径；不对外暴露） */
    private String filePath;

    /** 对象存储提供者（local/minio；空=历史本地文件，读路径回落 knows.resume.storePath） */
    private String storageProvider;

    /** 文件类型（pdf/docx/txt/md） */
    private String fileType;

    /** 文件大小（字节） */
    private Long fileSize;

    /** 解析后简历全文 */
    private String rawText;

    /** 解析文本字符数 */
    private Integer textLength;
}
