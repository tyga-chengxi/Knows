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
}
